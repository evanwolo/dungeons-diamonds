package com.dugoutsanddragons.websocket;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class GameWebSocketHandler extends TextWebSocketHandler {
    private static final String OUTBOUND_SESSION = GameWebSocketHandler.class.getName() + ".outbound";

    private final WsMessageRouter router;

    public GameWebSocketHandler(WsMessageRouter router) {
        this.router = router;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(8 * 1024);
        session.getAttributes().put(OUTBOUND_SESSION,
                new ConcurrentWebSocketSessionDecorator(session, 5_000, 64 * 1024));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        router.route(outbound(session), message.getPayload());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        router.disconnect(outbound(session));
    }

    private WebSocketSession outbound(WebSocketSession session) {
        return (WebSocketSession) session.getAttributes().getOrDefault(OUTBOUND_SESSION, session);
    }
}
