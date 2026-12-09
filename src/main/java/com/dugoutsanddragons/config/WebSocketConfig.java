package com.dugoutsanddragons.config;

import com.dugoutsanddragons.websocket.AuthHandshakeInterceptor;
import com.dugoutsanddragons.websocket.GameWebSocketHandler;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final GameWebSocketHandler handler;
    private final AuthHandshakeInterceptor authentication;
    private final String publicOrigin;

    public WebSocketConfig(
            GameWebSocketHandler handler,
            AuthHandshakeInterceptor authentication,
            @Value("${dugouts.public-origin:}") String publicOrigin) {
        this.handler = handler;
        this.authentication = authentication;
        this.publicOrigin = publicOrigin;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        var registration = registry.addHandler(handler, "/ws").addInterceptors(authentication);
        if (!publicOrigin.isEmpty()) registration.setAllowedOrigins(publicOrigin);
    }
}
