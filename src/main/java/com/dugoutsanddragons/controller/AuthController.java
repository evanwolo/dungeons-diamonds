package com.dugoutsanddragons.controller;

import com.dugoutsanddragons.config.AppProperties;
import com.dugoutsanddragons.config.ClientIpResolver;
import com.dugoutsanddragons.config.RequestBudget;
import com.dugoutsanddragons.dto.ApiError;
import com.dugoutsanddragons.dto.AuthDtos;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.service.AuthService;
import com.dugoutsanddragons.websocket.GameWebSocketHandler;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private static final DateTimeFormatter ISO_UTC =
            DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC);
    private final AuthService authService;
    private final AppProperties properties;
    private final RequestBudget budget;
    private final ClientIpResolver clientIpResolver;
    private final GameWebSocketHandler sockets;

    @Value("${dugouts.secure-cookies:false}")
    private boolean secureCookies;

    public AuthController(
            AuthService authService,
            AppProperties properties,
            RequestBudget budget,
            ClientIpResolver clientIpResolver,
            GameWebSocketHandler sockets) {
        this.authService = authService;
        this.properties = properties;
        this.budget = budget;
        this.clientIpResolver = clientIpResolver;
        this.sockets = sockets;
    }

    @GetMapping("/nonce")
    public AuthDtos.NonceResponse nonce(HttpServletRequest request) {
        var issue = authService.issueNonce(clientIp(request), userAgent(request));
        return new AuthDtos.NonceResponse(issue.nonce(), ISO_UTC.format(issue.expiresAt()));
    }

    @PostMapping("/register")
    public ResponseEntity<AuthDtos.AuthResponse> register(
            @Valid @RequestBody AuthDtos.RegisterRequest request, HttpServletRequest httpRequest) {
        User user = authService.register(request, clientIp(httpRequest), userAgent(httpRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(user));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(
            @Valid @RequestBody AuthDtos.LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse response) {
        if (!budget.allow(
                "login:"
                        + clientIp(httpRequest)
                        + ":"
                        + request.username().toLowerCase(Locale.ROOT),
                12)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", "60")
                    .body(
                            new ApiError(
                                    "RATE_LIMITED",
                                    "Too many sign-in attempts. Try again shortly."));
        }
        var result = authService.login(request, clientIp(httpRequest), userAgent(httpRequest));
        response.addHeader(
                "Set-Cookie",
                sessionCookie(result.token(), properties.sessionTtlHours() * 3600).toString());
        return ResponseEntity.ok(toResponse(result.user()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        String token = cookieValue(request);
        authService.logout(token);
        sockets.closeSessionSockets(token);
        response.addHeader("Set-Cookie", sessionCookie("", 0).toString());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public AuthDtos.AuthResponse me(HttpServletRequest request) {
        return toResponse(authService.restore((User) request.getAttribute("authUser")));
    }

    private AuthDtos.AuthResponse toResponse(User user) {
        return new AuthDtos.AuthResponse(user.id(), user.username(), user.activeGameId());
    }

    private String cookieValue(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (jakarta.servlet.http.Cookie cookie : request.getCookies()) {
                if (properties.sessionCookieName().equals(cookie.getName()))
                    return cookie.getValue();
            }
        }
        return null;
    }

    private String clientIp(HttpServletRequest request) {
        return clientIpResolver.resolve(request);
    }

    private String userAgent(HttpServletRequest request) {
        return request.getHeader("User-Agent");
    }

    private ResponseCookie sessionCookie(String value, int maxAge) {
        return ResponseCookie.from(properties.sessionCookieName(), value)
                .httpOnly(true)
                .secure(secureCookies)
                .path("/")
                .sameSite("Lax")
                .maxAge(maxAge)
                .build();
    }
}
