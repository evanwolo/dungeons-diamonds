package com.dugoutsanddragons.controller;

import static com.dugoutsanddragons.controller.GameControllerIntegrationTest.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dugoutsanddragons.repository.GameRepository;
import com.dugoutsanddragons.repository.SessionRepository;
import com.dugoutsanddragons.repository.UserRepository;
import com.dugoutsanddragons.service.AuthService;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.autoconfigure.exclude=",
            "spring.datasource.url=jdbc:h2:mem:game-ws;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.mode=always",
            "spring.sql.init.data-locations=classpath:seed.sql"
        })
@AutoConfigureMockMvc
class GameWebSocketIntegrationTest {
    @LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired SessionRepository sessions;
    @Autowired AuthService auth;
    @MockitoSpyBean GameRepository games;

    @Test
    void sendsOnlyCommittedStateAndGameOverPingsToGameMembers() throws Exception {
        var fixture = fixture("ws", jdbc, users, sessions, auth);
        var bystander = account("wsObserver", users, sessions, auth);
        try (var client = HttpClient.newHttpClient();
                var home = connect(client, fixture.home());
                var away = connect(client, fixture.away());
                var outside = connect(client, bystander.cookie())) {
            long gameId = fixture.id();
            home.join(gameId);
            away.join(gameId);
            outside.send("{\"type\":\"JOIN_GAME\",\"payload\":{\"gameId\":" + gameId + "}}");
            assertThat(outside.next("WS_ERROR").path("code").asText())
                    .isEqualTo("ROOM_ACCESS_DENIED");

            doThrow(new IllegalStateException("simulated state write failure"))
                    .doCallRealMethod()
                    .when(games)
                    .saveState(any());
            mvc.perform(
                            post(path(gameId, "move"))
                                    .cookie(fixture.home())
                                    .contentType("application/json")
                                    .content(pitchBody(fixture.pitchId())))
                    .andExpect(status().isInternalServerError());
            assertThat(home.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();
            assertThat(away.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();

            mvc.perform(
                            post(path(gameId, "move"))
                                    .cookie(fixture.home())
                                    .contentType("application/json")
                                    .content(pitchBody(fixture.pitchId())))
                    .andExpect(status().isOk());
            JsonNode update = home.next("GAME_STATE_UPDATED");
            assertThat(update.path("gameId").asLong()).isEqualTo(gameId);
            assertThat(update.path("turnNumber").asInt()).isEqualTo(2);
            assertThat(update.size()).isEqualTo(2);
            assertThat(away.next("GAME_STATE_UPDATED")).isEqualTo(update);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT turn_number FROM game_state WHERE game_id = ?",
                                    Integer.class,
                                    gameId))
                    .isEqualTo(2);
            assertThat(outside.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();

            mvc.perform(post(path(gameId, "concede")).cookie(fixture.home()))
                    .andExpect(status().isOk());
            JsonNode end = away.next("GAME_OVER");
            assertThat(end.path("winnerUserId").asLong()).isEqualTo(fixture.awayId());
            assertThat(end.path("status").asText()).isEqualTo("CONCEDED");
            assertThat(home.next("GAME_OVER")).isEqualTo(end);
            assertThat(outside.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();
        }
    }

    @Test
    void gameChatRequiresJoinedRoomAndHistoryIsParticipantOnly() throws Exception {
        var game = fixture("chat", jdbc, users, sessions, auth);
        var outsider = account("chatOut", users, sessions, auth);
        String frame =
                mapper.writeValueAsString(
                        java.util.Map.of(
                                "type",
                                "CHAT_SEND",
                                "payload",
                                java.util.Map.of(
                                        "roomType",
                                        "GAME",
                                        "gameId",
                                        game.id(),
                                        "message",
                                        "Good pitch!")));
        try (var client = HttpClient.newHttpClient();
                var home = connect(client, game.home());
                var away = connect(client, game.away());
                var observer = connect(client, outsider.cookie())) {
            home.send(frame);
            assertThat(home.next("WS_ERROR").path("code").asText()).isEqualTo("ROOM_ACCESS_DENIED");
            home.join(game.id());
            away.join(game.id());
            home.send(frame);
            var received = away.next("CHAT_MESSAGE");
            assertThat(received.path("userId").asLong()).isEqualTo(game.homeId());
            assertThat(home.next("CHAT_MESSAGE")).isEqualTo(received);
            assertThat(observer.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();
            var history = get(path(game.id(), "chat"));
            var body =
                    mvc.perform(history.cookie(game.away()))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            assertThat(mapper.readTree(body).get(0)).isEqualTo(received);
            for (int i = 1; i <= 51; i++) {
                jdbc.update(
                        "INSERT INTO chat_messages (room_type, game_id, user_id, message) VALUES (?, ?, ?, ?)",
                        "GAME",
                        game.id(),
                        game.awayId(),
                        "Message " + i);
            }
            var restored =
                    mvc.perform(get(path(game.id(), "chat")).cookie(game.home()))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            var recent = mapper.readTree(restored);
            assertThat(recent.size()).isEqualTo(50);
            assertThat(recent.get(0).path("message").asText()).isEqualTo("Message 2");
            assertThat(recent.get(49).path("message").asText()).isEqualTo("Message 51");
            mvc.perform(get(path(game.id(), "chat")).cookie(outsider.cookie()))
                    .andExpect(status().isForbidden());
        }
    }

    private Peer connect(HttpClient client, Cookie cookie) {
        var peer = new Peer();
        peer.socket =
                client.newWebSocketBuilder()
                        .header("Cookie", cookie.getName() + "=" + cookie.getValue())
                        .buildAsync(URI.create("ws://localhost:" + port + "/ws"), peer)
                        .orTimeout(5, TimeUnit.SECONDS)
                        .join();
        return peer;
    }

    private class Peer implements WebSocket.Listener, AutoCloseable {
        private final LinkedBlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        private final StringBuilder fragment = new StringBuilder();
        private WebSocket socket;

        void join(long gameId) throws Exception {
            send("{\"type\":\"JOIN_GAME\",\"payload\":{\"gameId\":" + gameId + "}}");
            // The next frame is a synchronization barrier for an otherwise acknowledgement-free
            // join.
            send("{}");
            assertThat(next("WS_ERROR").path("code").asText()).isEqualTo("VALIDATION_ERROR");
        }

        void send(String frame) {
            socket.sendText(frame, true).join();
        }

        JsonNode next(String type) throws InterruptedException {
            JsonNode message = messages.poll(5, TimeUnit.SECONDS);
            assertThat(message).as("expected %s", type).isNotNull();
            assertThat(message.path("type").asText()).isEqualTo(type);
            return message.path("payload");
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            fragment.append(data);
            if (last) {
                try {
                    messages.add(mapper.readTree(fragment.toString()));
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
                fragment.setLength(0);
            }
            socket.request(1);
            return null;
        }

        @Override
        public void close() {
            socket.abort();
        }
    }
}
