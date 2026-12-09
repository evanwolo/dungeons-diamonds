package com.dugoutsanddragons.config;

import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.service.AuthService;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class SessionInterceptor implements HandlerInterceptor {
    private final AuthService authService;
    private final AppProperties properties;

    public SessionInterceptor(AuthService authService, AppProperties properties) {
        this.authService = authService;
        this.properties = properties;
    }

    @Override
    public boolean preHandle(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull Object handler) {
        User user = authService.resolve(cookieValue(request));
        request.setAttribute("authUser", user);
        return true;
    }

    private String cookieValue(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (properties.sessionCookieName().equals(cookie.getName()))
                    return cookie.getValue();
            }
        }
        return null;
    }
}
