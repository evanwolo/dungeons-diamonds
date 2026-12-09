package com.dugoutsanddragons.websocket;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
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
    private final int maxConnections;
    private final Set<String> activeSessions = ConcurrentHashMap.newKeySet();

    public GameWebSocketHandler(WsMessageRouter router,
                                @Value("${dugouts.ws.max-connections:500}") int maxConnections) {
        if (maxConnections <= 0) {
            throw new IllegalArgumentException("dugouts.ws.max-connections must be positive");
        }
        this.router = router;
        this.maxConnections = maxConnections;
    }

    public boolean isAtCapacity() {
        return activeSessions.size() >= maxConnections;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        if (!admitSession(session.getId())) {
            session.close(CloseStatus.SERVICE_OVERLOAD);
            return;
        }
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
        activeSessions.remove(session.getId());
        router.disconnect(outbound(session));
    }

    private synchronized boolean admitSession(String sessionId) {
        if (activeSessions.size() >= maxConnections) {
            return false;
        }
        return activeSessions.add(sessionId);
    }

    private WebSocketSession outbound(WebSocketSession session) {
        return (WebSocketSession) session.getAttributes().getOrDefault(OUTBOUND_SESSION, session);
    }
}
