package com.dugoutsanddragons.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.dugoutsanddragons.model.Session;
import com.dugoutsanddragons.repository.GameRepository;
import com.dugoutsanddragons.repository.SessionRepository;
import com.dugoutsanddragons.repository.UserRepository;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.autoconfigure.exclude=",
            "spring.datasource.url=jdbc:h2:mem:matchmaking;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.mode=always",
            "spring.sql.init.data-locations=classpath:seed.sql"
        })
@AutoConfigureMockMvc
class LobbyMatchIntegrationTest {
    @LocalServerPort private int port;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private UserRepository users;
    @Autowired private SessionRepository sessions;
    @MockitoSpyBean private GameRepository games;

    private final HttpClient client = HttpClient.newHttpClient();
    private final List<Peer> peers = new ArrayList<>();

    @AfterEach
    void disconnect() {
        peers.forEach(peer -> peer.socket.abort());
        client.close();
    }

    @Test
    void challengeIsPrivateAndConcurrentAcceptsCreateOneImmutableMatch() throws Exception {
        Peer away = join("matchAway");
        Peer home = join("matchHome");
        Peer observer = join("observer");
        jdbc.update(
                "INSERT INTO chat_messages (room_type, user_id, message) VALUES (?, ?, ?)",
                "LOBBY",
                observer.id,
                "<chat>");
        long challenge = create(away, home);
        assertThat(home.next("CHALLENGE_RECEIVED").path("challengeId").asLong())
                .isEqualTo(challenge);
        assertThat(home.nextPending("CHALLENGE_RECEIVED")).isNull();
        assertThat(state(observer).path("recentChat").get(0).path("message").asText())
                .isEqualTo("<chat>");
        assertThat(state(observer).path("pendingChallenges")).isEmpty();
        assertThat(state(home).path("pendingChallenges").get(0).path("challengerId").asLong())
                .isEqualTo(away.id);
        assertThat(observer.nextPending("CHALLENGE_RECEIVED")).isNull();
        assertThat(away.nextPending("CHALLENGE_RECEIVED")).isNull();
        long otherChallenge = create(observer, away);
        away.next("CHALLENGE_RECEIVED");
        challenge(home, away)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_CHALLENGE"));
        challenge(home, home)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SELF_CHALLENGE"));
        respond(observer, challenge, "ACCEPT").andExpect(status().isForbidden());
        respond(away, challenge, "ACCEPT").andExpect(status().isForbidden());

        var first = CompletableFuture.supplyAsync(() -> accept(home, challenge));
        var second = CompletableFuture.supplyAsync(() -> accept(home, challenge));
        var outcomes = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        assertThat(outcomes)
                .extracting(result -> result.getResponse().getStatus())
                .containsExactlyInAnyOrder(200, 409);
        var accepted =
                outcomes.stream()
                        .filter(result -> result.getResponse().getStatus() == 200)
                        .findFirst()
                        .orElseThrow();
        long game =
                mapper.readTree(accepted.getResponse().getContentAsString())
                        .path("gameId")
                        .asLong();
        assertThat(home.next("GAME_STARTED").path("gameId").asLong()).isEqualTo(game);
        assertThat(away.next("GAME_STARTED").path("gameId").asLong()).isEqualTo(game);
        assertThat(observer.nextPending("GAME_STARTED")).isNull();

        assertThat(
                        jdbc.queryForMap(
                                "SELECT home_user_id, away_user_id, stadium_card_id FROM games WHERE id = ?",
                                game))
                .containsEntry("home_user_id", home.id)
                .containsEntry("away_user_id", away.id)
                .containsEntry("stadium_card_id", 7L);
        assertThat(
                        jdbc.queryForMap(
                                """
                SELECT current_turn_user_id, inning, half, turn_phase, home_pitcher_stamina, away_pitcher_stamina
                FROM game_state WHERE game_id = ?
                """,
                                game))
                .containsEntry("current_turn_user_id", home.id)
                .containsEntry("inning", 1)
                .containsEntry("half", "TOP")
                .containsEntry("turn_phase", "AWAITING_PITCH");
        assertThat(count("SELECT COUNT(*) FROM games WHERE home_user_id = ?", home.id))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM game_rosters WHERE game_id = ?", game))
                .isEqualTo(28);
        for (Peer player : List.of(home, away)) {
            assertThat(
                            count(
                                    "SELECT COUNT(*) FROM game_tactical_cards WHERE game_id = ? AND user_id = ? AND zone = ?",
                                    game,
                                    player.id,
                                    "HAND"))
                    .isEqualTo(3);
            assertThat(
                            count(
                                    "SELECT COUNT(*) FROM game_tactical_cards WHERE game_id = ? AND user_id = ? AND zone = ?",
                                    game,
                                    player.id,
                                    "DECK"))
                    .isEqualTo(3);
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM challenges WHERE id = ?",
                                String.class,
                                otherChallenge))
                .isEqualTo("CANCELLED");
        assertThat(state(observer).path("onlinePlayers").toString())
                .doesNotContain("matchHome", "matchAway");
        mvc.perform(get("/api/lobby/state").cookie(home.cookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        challenge(observer, home)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TARGET_UNAVAILABLE"));

        long snapped =
                jdbc.queryForObject(
                        """
                SELECT card_id FROM game_rosters WHERE game_id = ? AND user_id = ? AND slot_type = ? AND slot_index = ?
                """,
                        Long.class,
                        game,
                        home.id,
                        "BATTER",
                        0);
        jdbc.update(
                "DELETE FROM user_loadout_slots WHERE user_id = ? AND slot_type = ? AND slot_index = ?",
                home.id,
                "BATTER",
                0);
        assertThat(
                        count(
                                "SELECT COUNT(*) FROM game_rosters WHERE game_id = ? AND card_id = ?",
                                game,
                                snapped))
                .isEqualTo(1);
    }

    @Test
    void failureAfterGameInsertRollsBackAndCanRetry() throws Exception {
        Peer away = join("rollbackAway");
        Peer home = join("rollbackHome");
        long challengeId = create(away, home);
        doThrow(new IllegalStateException("simulated persistence failure"))
                .doCallRealMethod()
                .when(games)
                .insertInitialState(any());
        respond(home, challengeId, "ACCEPT").andExpect(status().isInternalServerError());
        assertThat(count("SELECT COUNT(*) FROM games WHERE home_user_id = ?", home.id)).isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM challenges WHERE id = ?",
                                String.class,
                                challengeId))
                .isEqualTo("PENDING");
        assertThat(home.nextPending("GAME_STARTED")).isNull();

        respond(home, challengeId, "ACCEPT").andExpect(status().isOk());
        assertThat(home.next("GAME_STARTED").path("gameId").asLong()).isPositive();
    }

    @Test
    void invalidLoadoutLeavesChallengePendingAndDeclineNotifiesOnlySender() throws Exception {
        Peer away = join("invalidAway");
        Peer home = join("invalidHome");
        long challengeId = create(away, home);
        jdbc.update(
                "DELETE FROM user_loadout_slots WHERE user_id = ? AND slot_type = ?",
                home.id,
                "BATTER");
        respond(home, challengeId, "ACCEPT")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_LOADOUT"));
        assertThat(count("SELECT COUNT(*) FROM games WHERE home_user_id = ?", home.id)).isZero();
        respond(home, challengeId, "DECLINE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"))
                .andExpect(jsonPath("$.gameId").isEmpty());
        assertThat(away.next("CHALLENGE_DECLINED").path("challengeId").asLong())
                .isEqualTo(challengeId);
        assertThat(home.nextPending("CHALLENGE_DECLINED")).isNull();
        respond(home, challengeId, "DECLINE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHALLENGE_NOT_PENDING"));
    }

    private int count(String query, Object... args) {
        return jdbc.queryForObject(query, Integer.class, args);
    }

    private JsonNode state(Peer peer) throws Exception {
        return parse(
                mvc.perform(get("/api/lobby/state").cookie(peer.cookie))
                        .andExpect(status().isOk()));
    }

    private long create(Peer from, Peer to) throws Exception {
        return parse(challenge(from, to).andExpect(status().isCreated()))
                .path("challengeId")
                .asLong();
    }

    private ResultActions challenge(Peer from, Peer to) throws Exception {
        return mvc.perform(
                post("/api/lobby/challenges")
                        .cookie(from.cookie)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of("challengedUserId", to.id))));
    }

    private ResultActions respond(Peer peer, long id, String action) throws Exception {
        return mvc.perform(
                post("/api/lobby/challenges/{challengeId}/respond", id)
                        .cookie(peer.cookie)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of("action", action))));
    }

    private MvcResult accept(Peer peer, long id) {
        try {
            return respond(peer, id, "ACCEPT").andReturn();
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private JsonNode parse(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private Peer join(String username) throws Exception {
        long id = users.insert(username, "unused");
        String token = "%064x".formatted(id);
        sessions.insert(
                new Session(token, id, "127.0.0.1", "test", Instant.now().plusSeconds(600)));
        var peer = new Peer(id, new Cookie("DD_SESSION", token));
        mvc.perform(get("/api/auth/me").cookie(peer.cookie)).andExpect(status().isOk());
        peer.socket =
                client.newWebSocketBuilder()
                        .header("Cookie", "DD_SESSION=" + token)
                        .buildAsync(URI.create("ws://localhost:" + port + "/ws"), peer)
                        .orTimeout(5, TimeUnit.SECONDS)
                        .join();
        peers.add(peer);
        peer.socket.sendText("{\"type\":\"JOIN_LOBBY\",\"payload\":{}}", true).join();
        peer.next("PRESENCE_UPDATE");
        return peer;
    }

    private class Peer implements WebSocket.Listener {
        private final long id;
        private final Cookie cookie;
        private final LinkedBlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        private final StringBuilder text = new StringBuilder();
        private WebSocket socket;

        Peer(long id, Cookie cookie) {
            this.id = id;
            this.cookie = cookie;
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                try {
                    frames.add(mapper.readTree(text.toString()));
                } catch (Exception invalid) {
                    throw new AssertionError(invalid);
                }
                text.setLength(0);
            }
            socket.request(1);
            return null;
        }

        JsonNode next(String type) throws Exception {
            JsonNode result = await(type, 5000);
            assertThat(result).as("expected %s for user %d", type, id).isNotNull();
            return result;
        }

        JsonNode nextPending(String type) throws Exception {
            return await(type, 250);
        }

        private JsonNode await(String type, long waitMs) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
            while (true) {
                JsonNode frame =
                        frames.poll(
                                Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (frame == null) return null;
                if (type.equals(frame.path("type").asText())) return frame.path("payload");
            }
        }
    }
}
