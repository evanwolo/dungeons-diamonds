package com.dugoutsanddragons.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.dugoutsanddragons.model.Session;
import com.dugoutsanddragons.repository.CardRepository;
import com.dugoutsanddragons.repository.SessionRepository;
import com.dugoutsanddragons.repository.UserRepository;
import com.dugoutsanddragons.service.AuthService;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@SpringBootTest(
        properties = {
            "spring.autoconfigure.exclude=",
            "spring.datasource.url=jdbc:h2:mem:game-api;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.mode=always",
            "spring.sql.init.data-locations=classpath:seed.sql"
        })
@AutoConfigureMockMvc
class GameControllerIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired SessionRepository sessions;
    @Autowired AuthService auth;
    @MockitoSpyBean CardRepository cards;

    @Test
    void servesRoleSpecificStateAndSerializesConcurrentMoves() throws Exception {
        Fixture fixture = fixture("roles");
        long game = fixture.id();
        Cookie home = fixture.home();
        Cookie away = fixture.away();
        var outsider = account("outsider", users, sessions, auth);
        mvc.perform(get(path(game, "state"))).andExpect(status().isUnauthorized());
        mvc.perform(get(path(game, "state")).cookie(outsider.cookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get(path(Long.MAX_VALUE, "state")).cookie(home))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        var homeView =
                mapper.readTree(
                        mvc.perform(get(path(game, "state")).cookie(home))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.viewerSide").value("HOME"))
                                .andExpect(jsonPath("$.isViewerTurn").value(true))
                                .andExpect(jsonPath("$.pitcherArsenal.length()").value(3))
                                .andExpect(jsonPath("$.basicPlays.length()").value(3))
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        var awayView =
                mapper.readTree(
                        mvc.perform(get(path(game, "state")).cookie(away))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.viewerSide").value("AWAY"))
                                .andExpect(jsonPath("$.pitcherArsenal").isEmpty())
                                .andExpect(jsonPath("$.scoutingHint").isEmpty())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(homeView.path("tacticalHand"))
                .hasSize(3)
                .doesNotContainAnyElementsOf(awayView.path("tacticalHand"));
        assertThat(awayView.path("tacticalHand")).hasSize(3);
        mvc.perform(
                        post(path(game, "move"))
                                .cookie(home)
                                .contentType("application/json")
                                .content(
                                        "{\"actionType\":\"PITCH\",\"pitchCardId\":999999,\"playCardId\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ILLEGAL_CARD_USAGE"));

        var first = CompletableFuture.supplyAsync(() -> pitch(fixture));
        var second = CompletableFuture.supplyAsync(() -> pitch(fixture));
        assertThat(moveStatuses(first, second)).containsExactlyInAnyOrder(200, 403);
        for (Cookie viewer : new Cookie[] {home, away}) {
            var response =
                    mvc.perform(get(path(game, "state")).cookie(viewer))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.turnPhase").value("AWAITING_SWING"))
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            assertThat(response)
                    .doesNotContain("pending_pitch_json", "pendingPitch", "pitchCardId");
        }
        mvc.perform(
                        post(path(game, "move"))
                                .cookie(away)
                                .contentType("application/json")
                                .content("{\"actionType\":\"BATTER_ACTION\",\"playCardId\":6}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turnNumber").value(3));
        mvc.perform(get(path(game, "state")).cookie(away))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.latestEvent.turnNumber").value(2))
                .andExpect(jsonPath("$.recentEvents[0].turnNumber").value(2))
                .andExpect(jsonPath("$.recentEvents[0].diceLog").doesNotExist());
    }

    @Test
    void terminalRewardsAreScopedAndFailedGrantRollsBackTheFinish() throws Exception {
        Fixture fixture = fixture("reward");
        long game = fixture.id();
        jdbc.update("UPDATE game_state SET inning = ? WHERE game_id = ?", 2, game);
        doCallRealMethod()
                .doThrow(new IllegalStateException("simulated grant failure"))
                .doCallRealMethod()
                .when(cards)
                .grantReward(eq(fixture.awayId()), anyLong(), eq(game));
        mvc.perform(post(path(game, "concede")).cookie(fixture.home()))
                .andExpect(status().isInternalServerError());
        assertThat(jdbc.queryForObject("SELECT status FROM games WHERE id = ?", String.class, game))
                .isEqualTo("ACTIVE");
        assertThat(rewardCount(game)).isZero();
        mvc.perform(post(path(game, "concede")).cookie(fixture.home()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.winnerUserId").value(fixture.awayId()));
        mvc.perform(post(path(game, "concede")).cookie(fixture.home()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GAME_FINISHED"));
        mvc.perform(get(path(game, "state")).cookie(fixture.away()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isViewerTurn").value(false))
                .andExpect(jsonPath("$.turnPhase").isEmpty())
                .andExpect(jsonPath("$.postMatchRewards.length()").value(3));
        mvc.perform(get(path(game, "state")).cookie(fixture.home()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.postMatchRewards.length()").value(1));
        assertThat(rewardCount(game)).isEqualTo(4);

        jdbc.update(
                "INSERT INTO games (home_user_id, away_user_id, stadium_card_id) VALUES (?, ?, ?)",
                fixture.awayId(),
                fixture.homeId(),
                7L);
        long rematch =
                jdbc.queryForObject(
                        "SELECT id FROM games WHERE home_user_id = ? AND away_user_id = ?",
                        Long.class,
                        fixture.awayId(),
                        fixture.homeId());
        jdbc.update(
                """
                INSERT INTO game_state (game_id, inning, current_turn_user_id, home_pitcher_stamina, away_pitcher_stamina)
                VALUES (?, 2, ?, 75, 75)
                """,
                rematch,
                fixture.awayId());
        mvc.perform(post(path(rematch, "concede")).cookie(fixture.away()))
                .andExpect(status().isOk());
        assertThat(rewardCount(rematch)).isZero();

        Fixture early = fixture("early");
        mvc.perform(post(path(early.id(), "concede")).cookie(early.home()))
                .andExpect(status().isOk());
        assertThat(rewardCount(early.id())).isZero();
    }

    @Test
    void resolvedWalkoffFinishesAndGrantsWinnerAndRunnerUpPacks() throws Exception {
        Fixture fixture = fixture("walkoff");
        long game = fixture.id();
        long runner =
                jdbc.queryForObject(
                        """
                SELECT card_id FROM game_rosters WHERE game_id = ? AND user_id = ? AND slot_type = ? AND slot_index = ?
                """,
                        Long.class,
                        game,
                        fixture.homeId(),
                        "BATTER",
                        1);
        long awayPitch =
                jdbc.queryForObject(
                        """
                SELECT card_id FROM game_rosters WHERE game_id = ? AND user_id = ? AND slot_type = ? AND slot_index = ?
                """,
                        Long.class,
                        game,
                        fixture.awayId(),
                        "PITCH",
                        0);
        String wildPitch =
                mapper.writeValueAsString(
                        new com.dugoutsanddragons.model.PendingPitch(
                                awayPitch,
                                1,
                                com.dugoutsanddragons.model.PitchPayload.PitchClass.FASTBALL,
                                91,
                                2300,
                                5,
                                com.dugoutsanddragons.model.PendingPitch.Zone.WILD_PITCH,
                                0,
                                0,
                                1,
                                1,
                                0,
                                0));
        jdbc.update(
                """
                UPDATE game_state SET inning = 3, half = 'BOTTOM', turn_phase = 'AWAITING_SWING',
                runner_3b_card_id = ?, pending_pitch_json = ? WHERE game_id = ?
                """,
                runner,
                wildPitch,
                game);
        mvc.perform(
                        post(path(game, "move"))
                                .cookie(fixture.home())
                                .contentType("application/json")
                                .content("{\"actionType\":\"BATTER_ACTION\",\"playCardId\":6}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gameStatus").value("FINISHED"));
        mvc.perform(get(path(game, "state")).cookie(fixture.home()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.winnerUserId").value(fixture.homeId()))
                .andExpect(jsonPath("$.latestEvent.outcomeCode").value("WILD_PITCH"))
                .andExpect(jsonPath("$.postMatchRewards.length()").value(3));
        assertThat(rewardCount(game)).isEqualTo(4);
    }

    private java.util.List<Integer> moveStatuses(
            CompletableFuture<Integer> first, CompletableFuture<Integer> second) throws Exception {
        return java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
    }

    private int pitch(Fixture fixture) {
        try {
            return mvc.perform(
                            post(path(fixture.id(), "move"))
                                    .cookie(fixture.home())
                                    .contentType("application/json")
                                    .content(pitchBody(fixture.pitchId())))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private int rewardCount(long gameId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_cards WHERE reward_game_id = ?", Integer.class, gameId);
    }

    private Fixture fixture(String prefix) {
        return fixture(prefix, jdbc, users, sessions, auth);
    }

    static String pitchBody(long pitchId) {
        return "{\"actionType\":\"PITCH\",\"playCardId\":1,\"pitchCardId\":" + pitchId + "}";
    }

    static String path(long game, String action) {
        return "/api/games/" + game + "/" + action;
    }

    static Fixture fixture(
            String prefix,
            JdbcTemplate jdbc,
            UserRepository users,
            SessionRepository sessions,
            AuthService auth) {
        var home = account(prefix + "Home", users, sessions, auth);
        var away = account(prefix + "Away", users, sessions, auth);
        jdbc.update(
                "INSERT INTO games (home_user_id, away_user_id, stadium_card_id) VALUES (?, ?, ?)",
                home.id(),
                away.id(),
                7L);
        long id =
                jdbc.queryForObject(
                        "SELECT id FROM games WHERE home_user_id = ?", Long.class, home.id());
        jdbc.update(
                """
                INSERT INTO game_state (game_id, current_turn_user_id, home_pitcher_stamina, away_pitcher_stamina)
                VALUES (?, ?, ?, ?)
                """,
                id,
                home.id(),
                75,
                75);
        for (Account user : new Account[] {home, away}) {
            jdbc.update(
                    """
                    INSERT INTO game_rosters (game_id, user_id, slot_type, slot_index, card_id, attached_to_card_id)
                    SELECT ?, user_id, slot_type, slot_index, card_id, attached_to_card_id FROM user_loadout_slots
                    WHERE user_id = ? AND slot_type IN ('BATTER', 'PITCHER', 'PITCH', 'EQUIPMENT')
                    """,
                    id,
                    user.id());
            jdbc.update(
                    """
                    INSERT INTO game_tactical_cards (game_id, user_id, card_id, zone, draw_order)
                    SELECT ?, user_id, card_id, CASE WHEN slot_index < 3 THEN 'HAND' ELSE 'DECK' END, slot_index
                    FROM user_loadout_slots WHERE user_id = ? AND slot_type = 'TACTICAL_DECK'
                    """,
                    id,
                    user.id());
        }
        long pitchId =
                jdbc.queryForObject(
                        """
                SELECT card_id FROM game_rosters WHERE game_id = ? AND user_id = ? AND slot_type = ? AND slot_index = ?
                """,
                        Long.class,
                        id,
                        home.id(),
                        "PITCH",
                        0);
        return new Fixture(id, home.id(), away.id(), home.cookie(), away.cookie(), pitchId);
    }

    static Account account(
            String name, UserRepository users, SessionRepository sessions, AuthService auth) {
        long id = users.insert(name, "unused");
        auth.restore(users.findById(id).orElseThrow());
        String token = "%064x".formatted(id);
        sessions.insert(
                new Session(token, id, "127.0.0.1", "test", Instant.now().plusSeconds(600)));
        return new Account(id, new Cookie("DD_SESSION", token));
    }

    record Account(long id, Cookie cookie) {}

    record Fixture(long id, long homeId, long awayId, Cookie home, Cookie away, long pitchId) {}
}
