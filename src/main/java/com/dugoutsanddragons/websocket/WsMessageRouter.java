package com.dugoutsanddragons.websocket;

import com.dugoutsanddragons.dto.ApiError;
import com.dugoutsanddragons.dto.WsEnvelope;
import com.dugoutsanddragons.exception.GameAccessException;
import com.dugoutsanddragons.exception.UnauthorizedException;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.service.AuthService;
import com.dugoutsanddragons.service.ChatService;
import com.dugoutsanddragons.service.GameService;
import com.dugoutsanddragons.service.GameService.GameEnded;
import com.dugoutsanddragons.service.GameService.MoveCommitted;
import com.dugoutsanddragons.service.LobbyService.ChallengeOpened;
import com.dugoutsanddragons.service.LobbyService.ChallengeRejected;
import com.dugoutsanddragons.service.LobbyService.MatchStarted;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

@Component
public class WsMessageRouter {
    private static final Logger LOGGER = LoggerFactory.getLogger(WsMessageRouter.class);
    private final ObjectMapper mapper;
    private final ObjectReader frameReader;
    private final AuthService auth;
    private final ChatService chat;
    private final GameService games;
    private final PresenceRegistry presence;

    public WsMessageRouter(ObjectMapper mapper, AuthService auth, ChatService chat, PresenceRegistry presence,
                           GameService games) {
        this.mapper = mapper;
        this.frameReader = mapper.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.auth = auth;
        this.chat = chat;
        this.presence = presence;
        this.games = games;
    }

    public void route(WebSocketSession session, String frame) throws IOException {
        try {
            User user = auth.resolve((String) session.getAttributes().get(AuthHandshakeInterceptor.SESSION_TOKEN));
            JsonNode envelope = frameReader.readValue(frame);
            if (envelope == null || !envelope.path("type").isTextual() || !envelope.path("payload").isObject()) {
                throw new IllegalArgumentException("Expected a message type and an object payload.");
            }
            JsonNode payload = envelope.get("payload");
            switch (envelope.get("type").textValue()) {
                case "JOIN_LOBBY" -> joinLobby(session);
                case "JOIN_GAME" -> joinGame(user, session, payload);
                case "CHAT_SEND" -> sendChat(user, session, payload);
                default -> throw new IllegalArgumentException("Unsupported message type.");
            }
        } catch (UnauthorizedException expired) {
            session.close(CloseStatus.POLICY_VIOLATION);
        } catch (ChatService.LobbyAccessDeniedException denied) {
            sendError(session, "ROOM_ACCESS_DENIED", denied.getMessage());
        } catch (GameAccessException denied) {
            sendError(session, "ROOM_ACCESS_DENIED", "Only participants can join a game room.");
        } catch (JsonProcessingException malformed) {
            sendError(session, "VALIDATION_ERROR", "Invalid JSON frame.");
        } catch (IllegalArgumentException invalid) {
            sendError(session, "VALIDATION_ERROR", invalid.getMessage());
        }
    }

    public synchronized void disconnect(WebSocketSession session) throws IOException {
        long userId = (long) session.getAttributes().get("userId");
        if (presence.remove(userId, session)) {
            broadcastPresence();
        }
    }

    private synchronized void joinLobby(WebSocketSession session) throws IOException {
        User user = auth.resolve((String) session.getAttributes().get(AuthHandshakeInterceptor.SESSION_TOKEN));
        if (user.activeGameId() != null) {
            disconnect(session);
            sendError(session, "ROOM_ACCESS_DENIED", "Players in an active game cannot join the lobby.");
            return;
        }
        WebSocketSession previous = presence.joinLobby(user, session);
        if (previous != null) {
            close(previous, CloseStatus.POLICY_VIOLATION);
        }
        broadcastPresence();
    }

    private synchronized void joinGame(User user, WebSocketSession session, JsonNode payload) throws IOException {
        JsonNode gameId = payload.path("gameId");
        if (!gameId.isIntegralNumber() || !gameId.canConvertToLong() || gameId.longValue() <= 0) {
            throw new IllegalArgumentException("A valid game ID is required.");
        }
        games.requireParticipant(gameId.longValue(), user.id());
        boolean wasInLobby = presence.containsPlayer(user.id());
        WebSocketSession previous = presence.joinGame(user, session, gameId.longValue());
        if (previous != null) close(previous, CloseStatus.POLICY_VIOLATION);
        if (wasInLobby) broadcastPresence();
    }

    @TransactionalEventListener
    public void onMoveCommitted(MoveCommitted event) {
        broadcastGame(event.payload().gameId(), new WsEnvelope<>("GAME_STATE_UPDATED", event.payload()));
    }

    @TransactionalEventListener
    public void onGameEnded(GameEnded event) {
        broadcastGame(event.payload().gameId(), new WsEnvelope<>("GAME_OVER", event.payload()));
    }

    private void broadcastGame(long gameId, WsEnvelope<?> envelope) {
        try {
            broadcast(envelope, presence.gameMembers(gameId));
        } catch (JsonProcessingException failure) {
            LOGGER.error("Could not encode WebSocket event {}.", envelope.type(), failure);
        }
    }

    @TransactionalEventListener
    public void onChallengeOpened(ChallengeOpened event) {
        notifyPlayer(presence.connectedPlayer(event.recipient()), new WsEnvelope<>("CHALLENGE_RECEIVED", event.payload()));
    }

    @TransactionalEventListener
    public void onChallengeRejected(ChallengeRejected event) {
        notifyPlayer(presence.connectedPlayer(event.recipient()), new WsEnvelope<>("CHALLENGE_DECLINED", event.payload()));
    }

    @TransactionalEventListener
    public synchronized void onMatchStarted(MatchStarted event) {
        var home = presence.moveToGame(event.homeUserId(), event.payload().gameId());
        var away = presence.moveToGame(event.awayUserId(), event.payload().gameId());
        var envelope = new WsEnvelope<>("GAME_STARTED", event.payload());
        notifyPlayer(home, envelope);
        notifyPlayer(away, envelope);
        try {
            broadcastPresence();
        } catch (JsonProcessingException failure) {
            LOGGER.error("Could not encode a presence update.", failure);
        }
    }

    private void notifyPlayer(PresenceRegistry.PlayerPresence recipient, WsEnvelope<?> envelope) {
        if (recipient == null) return;
        try {
            broadcast(envelope, List.of(recipient));
        } catch (JsonProcessingException failure) {
            LOGGER.error("Could not encode WebSocket event {}.", envelope.type(), failure);
        }
    }

    private synchronized void sendChat(User user, WebSocketSession session, JsonNode payload) throws IOException {
        if ("GAME".equals(payload.path("roomType").textValue())) {
            JsonNode id = payload.path("gameId");
            var member = presence.connectedPlayer(user.id());
            if (!id.isIntegralNumber() || !id.canConvertToLong() || member == null || member.session() != session
                    || !Long.valueOf(id.longValue()).equals(member.gameId())) {
                sendError(session, "ROOM_ACCESS_DENIED", "Join this game before sending game chat.");
                return;
            }
            var message = chat.sendGameMessage(id.longValue(), user, payload.path("message").textValue());
            broadcastGame(id.longValue(), new WsEnvelope<>("CHAT_MESSAGE", message));
            return;
        }
        if (!"LOBBY".equals(payload.path("roomType").textValue())
                || payload.hasNonNull("gameId")
                || !presence.isInLobby(user.id(), session)) {
            sendError(session, "ROOM_ACCESS_DENIED", "Join the lobby before sending lobby chat.");
            return;
        }
        if (user.activeGameId() != null) {
            disconnect(session);
        }
        var message = chat.sendLobbyMessage(user, payload.path("message").textValue());
        broadcast(new WsEnvelope<>("CHAT_MESSAGE", message), presence.snapshot());
    }

    private void broadcastPresence() throws JsonProcessingException {
        var recipients = presence.snapshot();
        var players = recipients.stream().map(PresenceRegistry.PlayerPresence::player).toList();
        broadcast(new WsEnvelope<>("PRESENCE_UPDATE", Map.of("onlinePlayers", players)), recipients);
    }

    private void broadcast(WsEnvelope<?> envelope, List<PresenceRegistry.PlayerPresence> recipients)
            throws JsonProcessingException {
        var message = new TextMessage(mapper.writeValueAsString(envelope));
        for (var recipient : recipients) {
            WebSocketSession session = recipient.session();
            try {
                if (session.isOpen()) {
                    session.sendMessage(message);
                }
            } catch (IOException | IllegalStateException failure) {
                close(session, CloseStatus.SERVER_ERROR);
            }
        }
    }

    private void sendError(WebSocketSession session, String code, String message) throws IOException {
        session.sendMessage(new TextMessage(mapper.writeValueAsString(
                new WsEnvelope<>("WS_ERROR", new ApiError(code, message)))));
    }

    private void close(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException ignored) {
            // The peer is already unreachable.
        }
    }
}
