package com.dugoutsanddragons.websocket;

import com.dugoutsanddragons.service.AuthService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Component
public class GameWebSocketHandler extends TextWebSocketHandler {
    private static final String OUTBOUND_SESSION =
            GameWebSocketHandler.class.getName() + ".outbound";
    private static final Logger LOG = LoggerFactory.getLogger(GameWebSocketHandler.class);
    private static final long JOIN_TIMEOUT = TimeUnit.SECONDS.toNanos(15);

    private final WsMessageRouter router;
    private final AuthService auth;
    private final PresenceRegistry presence;
    private final int maxConnections;
    private final int maxPerAccount;
    private final Map<String, Connection> activeSessions = new ConcurrentHashMap<>();

    public GameWebSocketHandler(
            WsMessageRouter router,
            AuthService auth,
            PresenceRegistry presence,
            @Value("${dugouts.ws.max-connections:500}") int maxConnections,
            @Value("${dugouts.ws.max-per-account:3}") int maxPerAccount) {
        if (maxConnections <= 0 || maxPerAccount <= 0) {
            throw new IllegalArgumentException("WebSocket connection limits must be positive");
        }
        this.router = router;
        this.auth = auth;
        this.presence = presence;
        this.maxConnections = maxConnections;
        this.maxPerAccount = maxPerAccount;
    }

    public boolean isAtCapacity() {
        return activeSessions.size() >= maxConnections;
    }

    boolean isAccountAtCapacity(long userId) {
        return activeSessions.values().stream()
                        .filter(active -> active.userId() == userId)
                        .limit(maxPerAccount)
                        .count()
                == maxPerAccount;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        session.setTextMessageSizeLimit(8 * 1024);
        var outbound = new ConcurrentWebSocketSessionDecorator(session, 5_000, 64 * 1024);
        session.getAttributes().put(OUTBOUND_SESSION, outbound);
        var connection =
                new Connection(
                        outbound,
                        (long) session.getAttributes().get("userId"),
                        (String)
                                session.getAttributes().get(AuthHandshakeInterceptor.SESSION_TOKEN),
                        System.nanoTime());
        if (!admitSession(connection)) {
            session.close(CloseStatus.SERVICE_OVERLOAD);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message)
            throws Exception {
        Connection connection = activeSessions.get(session.getId());
        if (connection != null) router.route(connection.socket(), message.getPayload());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status)
            throws Exception {
        activeSessions.remove(session.getId());
        router.disconnect(outbound(session));
    }

    public void closeSessionSockets(String token) {
        if (token == null) return;
        activeSessions.values().stream()
                .filter(connection -> token.equals(connection.token()))
                .forEach(this::close);
    }

    @Scheduled(fixedDelay = 5_000)
    void reapInactiveConnections() {
        var connections = List.copyOf(activeSessions.values());
        long now = System.nanoTime();
        for (Connection connection : connections) {
            var member = presence.connectedPlayer(connection.userId());
            if (now - connection.openedAt() >= JOIN_TIMEOUT
                    && (member == null || member.session() != connection.socket())) {
                close(connection);
            }
        }
        var tokens = activeSessions.values().stream().map(Connection::token).distinct().toList();
        if (tokens.isEmpty()) return;
        var valid = auth.resolveValidUserIds(tokens);
        for (Connection connection : connections) {
            if (activeSessions.get(connection.socket().getId()) == connection
                    && !Long.valueOf(connection.userId()).equals(valid.get(connection.token()))) {
                close(connection);
            }
        }
    }

    private void close(Connection connection) {
        try {
            connection.socket().close(CloseStatus.POLICY_VIOLATION);
        } catch (IOException | IllegalStateException failure) {
            LOG.warn("Unable to close an inactive WebSocket.", failure);
        } finally {
            if (!connection.socket().isOpen())
                activeSessions.remove(connection.socket().getId(), connection);
        }
    }

    private synchronized boolean admitSession(Connection connection) {
        if (activeSessions.size() >= maxConnections) {
            return false;
        }
        if (isAccountAtCapacity(connection.userId())) return false;
        return activeSessions.putIfAbsent(connection.socket().getId(), connection) == null;
    }

    private WebSocketSession outbound(WebSocketSession session) {
        return (WebSocketSession) session.getAttributes().getOrDefault(OUTBOUND_SESSION, session);
    }

    private record Connection(WebSocketSession socket, long userId, String token, long openedAt) {}
}
