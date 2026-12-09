package com.dugoutsanddragons.websocket;

import com.dugoutsanddragons.config.AppProperties;
import com.dugoutsanddragons.exception.UnauthorizedException;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.service.AuthService;

import jakarta.servlet.http.Cookie;

import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

@Component
public class AuthHandshakeInterceptor implements HandshakeInterceptor {
    static final String SESSION_TOKEN = AuthHandshakeInterceptor.class.getName() + ".token";

    private final AuthService auth;
    private final AppProperties properties;
    private final GameWebSocketHandler webSocketHandler;

    public AuthHandshakeInterceptor(
            AuthService auth, AppProperties properties, GameWebSocketHandler webSocketHandler) {
        this.auth = auth;
        this.properties = properties;
        this.webSocketHandler = webSocketHandler;
    }

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler handler,
            Map<String, Object> attributes) {
        if (webSocketHandler.isAtCapacity()) {
            response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            return false;
        }
        String token = cookieToken(request);
        try {
            User user = auth.resolve(token);
            if (webSocketHandler.isAccountAtCapacity(user.id())) {
                response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
                return false;
            }
            attributes.put("userId", user.id());
            attributes.put("username", user.username());
            attributes.put(SESSION_TOKEN, token);
            return true;
        } catch (UnauthorizedException denied) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler handler,
            Exception failure) {
        // Authentication is complete before the upgrade.
    }

    private String cookieToken(ServerHttpRequest request) {
        if (request instanceof ServletServerHttpRequest servlet) {
            Cookie[] cookies = servlet.getServletRequest().getCookies();
            if (cookies != null) {
                for (Cookie cookie : cookies) {
                    if (properties.sessionCookieName().equals(cookie.getName())) {
                        return cookie.getValue();
                    }
                }
            }
        }
        return null;
    }
}
