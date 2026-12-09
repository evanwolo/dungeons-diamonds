package com.dugoutsanddragons.config;

import com.dugoutsanddragons.dto.ApiError;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.Set;

@Component
public class RequestSecurityFilter extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(RequestSecurityFilter.class);
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final Set<String> AUTH_ENDPOINTS =
            Set.of("/api/auth/login", "/api/auth/logout", "/api/auth/register", "/api/auth/nonce");
    private final RequestBudget budget;
    private final ClientIpResolver clientIpResolver;
    private final ObjectMapper mapper;
    private final String publicOrigin;
    private final boolean secureCookies;

    public RequestSecurityFilter(
            RequestBudget budget,
            ClientIpResolver clientIpResolver,
            ObjectMapper mapper,
            @Value("${dugouts.public-origin:}") String publicOrigin,
            @Value("${dugouts.secure-cookies:false}") boolean secureCookies,
            @Value("${spring.datasource.url:}") String datasourceUrl) {
        this.budget = budget;
        this.clientIpResolver = clientIpResolver;
        this.mapper = mapper;
        if (secureCookies || !publicOrigin.isEmpty()) {
            URI origin = URI.create(publicOrigin);
            if (origin.getHost() == null
                    || origin.getUserInfo() != null
                    || !"https".equals(origin.getScheme())
                    || !origin.getRawPath().isEmpty()
                    || origin.getRawQuery() != null
                    || origin.getRawFragment() != null
                    || !secureCookies) {
                throw new IllegalArgumentException(
                        "Set secure cookies and an HTTPS public origin together");
            }
            validatePublicDatasourceTls(datasourceUrl);
        }
        this.publicOrigin = publicOrigin;
        this.secureCookies = secureCookies;
    }

    private static void validatePublicDatasourceTls(String datasourceUrl) {
        if (datasourceUrl == null
                || !datasourceUrl.regionMatches(
                        true, 0, "jdbc:mysql:", 0, "jdbc:mysql:".length())) {
            return;
        }
        int queryStart = datasourceUrl.indexOf('?');
        String query = queryStart >= 0 ? datasourceUrl.substring(queryStart + 1) : "";
        boolean verified = false;
        for (String param : query.split("&")) {
            int eq = param.indexOf('=');
            if (eq > 0 && "sslMode".equalsIgnoreCase(param.substring(0, eq))) {
                verified = "VERIFY_IDENTITY".equalsIgnoreCase(param.substring(eq + 1));
            }
        }
        if (!verified) {
            throw new IllegalArgumentException(
                    "Public deployment requires sslMode=VERIFY_IDENTITY on MySQL datasource URL");
        }
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain chain)
            throws IOException, ServletException {
        String origin = requestOrigin(request);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader(
                "Content-Security-Policy",
                "default-src 'self'; script-src 'self'; "
                        + "style-src 'self' https://fonts.googleapis.com; font-src 'self' https://fonts.gstatic.com; "
                        + "connect-src 'self' "
                        + origin.replaceFirst("^http", "ws")
                        + "; frame-ancestors 'none'; object-src 'none'; base-uri 'none'; form-action 'self'");
        if (secureCookies) response.setHeader("Strict-Transport-Security", "max-age=31536000");

        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        boolean api = path.startsWith("/api/");
        boolean socket = path.equals("/ws");
        if (!api && !socket) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader("Cache-Control", "no-store");
        boolean write = api && !SAFE_METHODS.contains(request.getMethod());
        if ((write || socket) && !validOrigin(request, origin)) {
            reject(response, 403, "ORIGIN_DENIED", "Request origin is not allowed.");
            return;
        }
        boolean auth = AUTH_ENDPOINTS.contains(path);
        String scope = auth ? path : socket ? "socket" : "api";
        if (!budget.allowRequest(
                scope,
                auth ? 300 : socket ? 600 : 6000,
                scope + ":" + clientIpResolver.resolve(request),
                auth ? 30 : socket ? 60 : 600)) {
            // Log once per scope/window, without request bodies, credentials, or token values.
            if (budget.allow("log:" + scope, 1))
                LOG.warn("Request rate limited in {} scope", scope);
            response.setHeader("Retry-After", "60");
            reject(response, 429, "RATE_LIMITED", "Too many requests. Try again shortly.");
            return;
        }
        if (!write) {
            chain.doFilter(request, response);
            return;
        }
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            reject(response, 413, "BODY_TOO_LARGE", "Request body is too large.");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            reject(response, 413, "BODY_TOO_LARGE", "Request body is too large.");
            return;
        }
        chain.doFilter(new BufferedRequest(request, body), response);
    }

    private boolean validOrigin(HttpServletRequest request, String expected) {
        if ("cross-site".equals(request.getHeader("Sec-Fetch-Site"))) return false;
        String origin = request.getHeader("Origin");
        if (origin == null)
            return true; // Non-browser clients and same-origin requests without Origin.
        return expected.equalsIgnoreCase(origin);
    }

    private String requestOrigin(HttpServletRequest request) {
        if (!publicOrigin.isEmpty()) return publicOrigin;
        String scheme = "https".equalsIgnoreCase(request.getScheme()) ? "https" : "http";
        String host = request.getServerName();
        if (host == null || !host.matches("[A-Za-z0-9.\\-:\\[\\]]+")) {
            return scheme + "://localhost";
        }
        if (host.contains(":") && !host.startsWith("[")) host = "[" + host + "]";
        int port = request.getServerPort();
        boolean defaultPort = port <= 0 || (request.isSecure() ? port == 443 : port == 80);
        return scheme + "://" + host + (defaultPort ? "" : ":" + port);
    }

    private void reject(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(), new ApiError(code, message));
    }

    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final ServletInputStream stream;

        private BufferedRequest(HttpServletRequest request, byte[] body) {
            super(request);
            var bytes = new ByteArrayInputStream(body);
            this.stream =
                    new ServletInputStream() {
                        @Override
                        public int read() {
                            return bytes.read();
                        }

                        @Override
                        public int read(byte[] target, int offset, int length) {
                            return bytes.read(target, offset, length);
                        }

                        @Override
                        public boolean isFinished() {
                            return bytes.available() == 0;
                        }

                        @Override
                        public boolean isReady() {
                            return true;
                        }

                        @Override
                        public void setReadListener(ReadListener listener) {
                            throw new UnsupportedOperationException(
                                    "API handlers use synchronous request bodies");
                        }
                    };
        }

        @Override
        public ServletInputStream getInputStream() {
            return stream;
        }
    }
}
