package com.dugoutsanddragons.config;

import com.dugoutsanddragons.websocket.AuthHandshakeInterceptor;
import com.dugoutsanddragons.websocket.GameWebSocketHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final GameWebSocketHandler handler;
    private final AuthHandshakeInterceptor authentication;

    public WebSocketConfig(GameWebSocketHandler handler, AuthHandshakeInterceptor authentication) {
        this.handler = handler;
        this.authentication = authentication;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws").addInterceptors(authentication);
    }
}
