package com.dugoutsanddragons.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dugoutsanddragons.model.Session;
import com.dugoutsanddragons.repository.SessionRepository;
import com.dugoutsanddragons.repository.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.autoconfigure.exclude=",
            "spring.datasource.url=jdbc:h2:mem:lobby;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.mode=always",
            "spring.sql.init.data-locations=classpath:seed.sql"
        })
class LobbyWebSocketIntegrationTest {
    private static final String JOIN =
            """
            {"type":"JOIN_LOBBY","payload":{}}
            """;
    private static final String CHAT =
            """
            {"type":"CHAT_SEND","payload":{"roomType":"LOBBY","message":"<b>Hello!</b>","userId":-1}}
            """;

    @LocalServerPort private int port;
    @Autowired private UserRepository users;
    @Autowired private SessionRepository sessions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

    private final HttpClient client = HttpClient.newHttpClient();
    private final List<Peer> peers = new ArrayList<>();

    @AfterEach
    void closePeers() {
        peers.forEach(peer -> peer.socket.abort());
        client.close();
    }

    @Test
    void rejectsMissingAndExpiredSessions() {
        assertUnauthorized(null);
        long userId = users.insert("expired", "unused");
        String token = token(userId, Instant.now().minusSeconds(60));
        assertUnauthorized(token);
    }

    @Test
    void broadcastsPresenceAndPersistedChatOnlyToLobbyMembers() throws Exception {
        Peer alice = connect("alice");
        Peer bob = connect("bob");
        Peer observer = connect("observer");

        observer.send(CHAT);
        assertThat(observer.next("WS_ERROR").path("code").asText()).isEqualTo("ROOM_ACCESS_DENIED");
        alice.send(JOIN);
        assertThat(alice.next("PRESENCE_UPDATE").path("onlinePlayers")).hasSize(1);
        bob.send(JOIN);
        JsonNode players = alice.next("PRESENCE_UPDATE").path("onlinePlayers");
        assertThat(players).hasSize(2);
        assertThat(players.get(0).path("username").asText()).isEqualTo("alice");
        assertThat(players.get(0).path("userId").asLong()).isEqualTo(alice.userId);
        bob.next("PRESENCE_UPDATE");

        alice.send(JOIN);
        assertThat(alice.next("PRESENCE_UPDATE").path("onlinePlayers")).isEqualTo(players);
        // Bob's next frame must be chat, not a presence event for the unchanged membership.
        alice.send(CHAT);
        JsonNode message = bob.next("CHAT_MESSAGE");
        assertThat(alice.next("CHAT_MESSAGE")).isEqualTo(message);
        assertThat(message.path("gameId").isNull()).isTrue();
        assertThat(message.path("username").asText()).isEqualTo("alice");
        assertThat(message.path("userId").asLong()).isEqualTo(alice.userId);
        assertThat(
                        jdbc.queryForMap(
                                "SELECT message, user_id FROM chat_messages WHERE id = ?",
                                message.path("id").asLong()))
                .containsEntry("message", "<b>Hello!</b>")
                .containsEntry("user_id", alice.userId);
        assertThat(observer.frames.poll(300, TimeUnit.MILLISECONDS)).isNull();

        bob.socket.sendClose(WebSocket.NORMAL_CLOSURE, "").join();
        assertThat(alice.next("PRESENCE_UPDATE").path("onlinePlayers")).hasSize(1);
    }

    @Test
    void validatesFramesAndRejectsActivePlayers() throws Exception {
        Peer active = connect("active");
        long opponentId = users.insert("opponent", "unused");
        Long stadiumId =
                jdbc.queryForObject(
                        "SELECT id FROM cards WHERE name = ?", Long.class, "Ironworks Field");
        jdbc.update(
                "INSERT INTO games (home_user_id, away_user_id, stadium_card_id) VALUES (?, ?, ?)",
                active.userId,
                opponentId,
                stadiumId);
        active.send(JOIN);
        assertThat(active.next("WS_ERROR").path("code").asText()).isEqualTo("ROOM_ACCESS_DENIED");
        active.send(CHAT);
        assertThat(active.next("WS_ERROR").path("code").asText()).isEqualTo("ROOM_ACCESS_DENIED");

        Peer lobby = connect("validator");
        lobby.send(JOIN);
        lobby.next("PRESENCE_UPDATE");
        for (String frame :
                List.of(
                        "{",
                        CHAT.replace("<b>Hello!</b>", " "),
                        CHAT.replace("<b>Hello!</b>", "x".repeat(501)))) {
            lobby.send(frame);
            assertThat(lobby.next("WS_ERROR").path("code").asText()).isEqualTo("VALIDATION_ERROR");
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM chat_messages WHERE user_id IN (?, ?)",
                                Integer.class,
                                active.userId,
                                lobby.userId))
                .isZero();
    }

    private void assertUnauthorized(String token) {
        assertThatThrownBy(() -> upgrade(token, new Peer(-1)))
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((WebSocketHandshakeException) error.getCause())
                                                        .getResponse()
                                                        .statusCode())
                                        .isEqualTo(401));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void closesInvalidIdleRecipientWithoutInterruptingAuthorizedDelivery(boolean expired)
            throws Exception {
        String senderName = expired ? "expiry_sender" : "logout_sender";
        Peer sender = connect(senderName);
        Peer recipient = connect(expired ? "expiry_recipient" : "logout_recipient");
        sender.send(JOIN);
        sender.next("PRESENCE_UPDATE");
        recipient.send(JOIN);
        recipient.next("PRESENCE_UPDATE");
        sender.next("PRESENCE_UPDATE");

        if (expired) {
            jdbc.update(
                    "UPDATE sessions SET expires_at = ? WHERE user_id = ?",
                    java.sql.Timestamp.from(Instant.now().minusSeconds(1)),
                    recipient.userId);
        } else {
            sessions.delete("%064x".formatted(recipient.userId));
        }
        sender.send(CHAT);
        assertThat(sender.next("CHAT_MESSAGE").path("username").asText()).isEqualTo(senderName);
        assertThat(recipient.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        assertThat(recipient.frames).isEmpty();
    }

    @Test
    void broadcastsChatToPopulatedLobbyUsingBatchedValidation() throws Exception {
        List<Peer> lobbyPeers = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            Peer peer = connect("crowd_" + i);
            lobbyPeers.add(peer);
            peer.send(JOIN);
            for (Peer joined : lobbyPeers) {
                joined.next("PRESENCE_UPDATE");
            }
        }
        long startNanos = System.nanoTime();
        lobbyPeers.getFirst().send(CHAT);
        for (Peer peer : lobbyPeers) {
            assertThat(peer.next("CHAT_MESSAGE").path("username").asText()).isEqualTo("crowd_0");
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        assertThat(elapsedMs).isLessThan(2_000L);
    }

    private Peer connect(String username) {
        long userId = users.insert(username, "unused");
        var peer = new Peer(userId);
        peer.socket = upgrade(token(userId, Instant.now().plusSeconds(300)), peer);
        peers.add(peer);
        return peer;
    }

    private String token(long userId, Instant expiry) {
        String token = "%064x".formatted(userId);
        sessions.insert(new Session(token, userId, "127.0.0.1", "test", expiry));
        return token;
    }

    private WebSocket upgrade(String token, Peer peer) {
        var builder = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5));
        if (token != null) {
            builder.header("Cookie", "DD_SESSION=" + token);
        }
        return builder.buildAsync(URI.create("ws://localhost:" + port + "/ws"), peer)
                .orTimeout(5, TimeUnit.SECONDS)
                .join();
    }

    private class Peer implements WebSocket.Listener {
        private final long userId;
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final LinkedBlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final StringBuilder fragments = new StringBuilder();
        private WebSocket socket;

        private Peer(long userId) {
            this.userId = userId;
        }

        @Override
        public java.util.concurrent.CompletionStage<?> onClose(
                WebSocket socket, int status, String reason) {
            closed.complete(status);
            return null;
        }

        @Override
        public java.util.concurrent.CompletionStage<?> onText(
                WebSocket socket, CharSequence data, boolean last) {
            fragments.append(data);
            if (last) {
                frames.add(fragments.toString());
                fragments.setLength(0);
            }
            socket.request(1);
            return null;
        }

        void send(String frame) {
            socket.sendText(frame, true).join();
        }

        JsonNode next(String type) throws Exception {
            String frame = frames.poll(5, TimeUnit.SECONDS);
            assertThat(frame).as("frame for %s", type).isNotNull();
            JsonNode envelope = mapper.readTree(frame);
            assertThat(envelope.path("type").asText()).isEqualTo(type);
            return envelope.path("payload");
        }
    }
}
