package com.dugoutsanddragons.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.dugoutsanddragons.model.Session;
import com.dugoutsanddragons.repository.SessionRepository;
import com.dugoutsanddragons.repository.UserRepository;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

@SpringBootTest(
        properties = {
            "spring.autoconfigure.exclude=",
            "spring.datasource.url=jdbc:h2:mem:loadout;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.mode=always",
            "spring.sql.init.data-locations=classpath:seed.sql"
        })
@AutoConfigureMockMvc
class LoadoutControllerTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private SessionRepository sessions;

    @Test
    void registrationCreatesTwentyOnePointKitAndReturnsTypedPayloads() throws Exception {
        var nonce =
                json(mvc.perform(get("/api/auth/nonce")).andExpect(status().isOk()))
                        .path("nonce")
                        .asText();
        long userId =
                json(mvc.perform(
                                        post("/api/auth/register")
                                                .contentType("application/json")
                                                .content(
                                                        mapper.writeValueAsString(
                                                                Map.of(
                                                                        "username",
                                                                        "newplayer",
                                                                        "password",
                                                                        "correct horse",
                                                                        "nonce",
                                                                        nonce))))
                                .andExpect(status().isCreated()))
                        .path("userId")
                        .asLong();
        Cookie cookie = session(userId);
        var loadout = loadout(cookie);
        assertThat(loadout.path("totalCost").asInt()).isEqualTo(25);
        assertThat(loadout.path("maxCost").asInt()).isEqualTo(40);
        assertThat(loadout.path("slots")).hasSize(21);
        var collection =
                json(mvc.perform(get("/api/cards").cookie(cookie)).andExpect(status().isOk()));
        assertThat(collection).hasSize(27);
        assertThat(
                        entries(collection)
                                .filter(
                                        card ->
                                                "RARE".equals(card.path("rarity").asText())
                                                        && "PITCH"
                                                                .equals(
                                                                        card.path("cardType")
                                                                                .asText()))
                                .count())
                .isEqualTo(1);
        assertThat(
                        entries(collection)
                                .filter(card -> "UNCOMMON".equals(card.path("rarity").asText()))
                                .count())
                .isEqualTo(2);
        assertThat(
                        entries(collection)
                                .filter(
                                        card ->
                                                "BASIC"
                                                        .equals(
                                                                card.path("payload")
                                                                        .path("tier")
                                                                        .asText()))
                                .count())
                .isEqualTo(6);
        assertThat(
                        jdbc.queryForObject(
                                """
                SELECT COUNT(*) FROM cards c JOIN user_cards u ON c.id = u.card_id
                WHERE u.user_id = ? AND c.origin = ? AND c.generation_seed IS NOT NULL
                """,
                                Integer.class,
                                userId,
                                "PROCEDURAL"))
                .isEqualTo(20);
    }

    @Test
    void concurrentRestoreBackfillsOnceAndLoginBackfillsAnotherAccount() throws Exception {
        long restoreId = users.insert("restoreuser", "unused");
        Cookie first = session(restoreId);
        var one = CompletableFuture.runAsync(() -> restore(first));
        var two = CompletableFuture.runAsync(() -> restore(first));
        CompletableFuture.allOf(one, two).get(15, TimeUnit.SECONDS);
        assertThat(grants(restoreId)).isEqualTo(27);
        restore(first);
        assertThat(grants(restoreId)).isEqualTo(27);

        long loginId =
                users.insert("loginuser", new BCryptPasswordEncoder().encode("correct horse"));
        assertThat(grants(loginId)).isZero();
        mvc.perform(
                        post("/api/auth/login")
                                .contentType("application/json")
                                .content(
                                        "{\"username\":\"loginuser\",\"password\":\"correct horse\"}"))
                .andExpect(status().isOk())
                .andExpect(cookie().exists("DD_SESSION"));
        assertThat(grants(loginId)).isEqualTo(27);

        long nonEmptyId = users.insert("notempty", "unused");
        jdbc.update(
                "INSERT INTO user_cards (user_id, card_id, source) VALUES (?, ?, ?)",
                nonEmptyId,
                1L,
                "BASIC_GRANT");
        restore(session(nonEmptyId));
        assertThat(grants(nonEmptyId)).isEqualTo(1);
    }

    @Test
    void validatesOwnershipAttachmentsAndCostWithoutChangingSavedLoadout() throws Exception {
        long owner = users.insert("editor", "unused");
        Cookie browser = session(owner);
        restore(browser);
        var baseline = loadout(browser);
        long rival = users.insert("rival", "unused");
        Cookie other = session(rival);
        restore(other);

        long foreignBatter =
                slot(loadout(other).path("slots"), "BATTER", 0).path("cardId").asLong();
        JsonNode foreign = baseline.path("slots").deepCopy();
        slot(foreign, "BATTER", 0).put("cardId", foreignBatter);
        invalid(browser, foreign);

        JsonNode wrongAttachment = baseline.path("slots").deepCopy();
        slot(wrongAttachment, "EQUIPMENT", 1).put("attachedToCardId", 7);
        invalid(browser, wrongAttachment);

        JsonNode basicPlay = baseline.path("slots").deepCopy();
        slot(basicPlay, "TACTICAL_DECK", 0).put("cardId", 1);
        invalid(browser, basicPlay);

        long pitcher = slot(baseline.path("slots"), "PITCHER", 0).path("cardId").asLong();
        jdbc.update("UPDATE cards SET loadout_cost = ? WHERE id = ?", 20, pitcher);
        invalid(browser, baseline.path("slots"));
        jdbc.update("UPDATE cards SET loadout_cost = ? WHERE id = ?", 2, pitcher);
        assertThat(loadout(browser)).isEqualTo(baseline);

        JsonNode swap = baseline.path("slots").deepCopy();
        slot(swap, "PITCH", 0).put("slotIndex", 3);
        var saved =
                json(
                        mvc.perform(
                                        put("/api/loadout")
                                                .cookie(browser)
                                                .contentType("application/json")
                                                .content(
                                                        mapper.writeValueAsString(
                                                                Map.of("slots", swap))))
                                .andExpect(status().isOk()));
        assertThat(slot(saved.path("slots"), "PITCH", 3).path("cardId").asLong())
                .isEqualTo(slot(baseline.path("slots"), "PITCH", 0).path("cardId").asLong());
        assertThat(loadout(browser)).isEqualTo(saved);
    }

    @Test
    void savesAndSelectsDecksForMatches() throws Exception {
        long userId = users.insert("deckbuilder", "unused");
        Cookie cookie = session(userId);
        restore(cookie);

        var initialList =
                json(mvc.perform(get("/api/decks").cookie(cookie)).andExpect(status().isOk()));
        assertThat(initialList.path("decks")).hasSize(1);
        long starterDeckId = initialList.path("decks").get(0).path("id").asLong();
        assertThat(initialList.path("activeDeckId").asLong()).isEqualTo(starterDeckId);
        assertThat(initialList.path("decks").get(0).path("name").asText())
                .isEqualTo("Starter Roster");

        JsonNode swappedSlots = initialList.path("decks").get(0).path("slots").deepCopy();
        long originalPitch0 = slot(swappedSlots, "PITCH", 0).path("cardId").asLong();
        long originalPitch1 = slot(swappedSlots, "PITCH", 1).path("cardId").asLong();
        slot(swappedSlots, "PITCH", 0).put("cardId", originalPitch1);
        slot(swappedSlots, "PITCH", 1).put("cardId", originalPitch0);

        var created =
                json(
                        mvc.perform(
                                        post("/api/decks")
                                                .cookie(cookie)
                                                .contentType("application/json")
                                                .content(
                                                        mapper.writeValueAsString(
                                                                Map.of(
                                                                        "name",
                                                                        "Speedball Alt",
                                                                        "slots",
                                                                        swappedSlots,
                                                                        "activate",
                                                                        false))))
                                .andExpect(status().isCreated()));
        long altDeckId = created.path("id").asLong();
        assertThat(created.path("active").asBoolean()).isFalse();
        assertThat(loadout(cookie).path("slots"))
                .isEqualTo(initialList.path("decks").get(0).path("slots"));

        var selectedList =
                json(
                        mvc.perform(post("/api/decks/" + altDeckId + "/select").cookie(cookie))
                                .andExpect(status().isOk()));
        assertThat(selectedList.path("activeDeckId").asLong()).isEqualTo(altDeckId);
        assertThat(slot(loadout(cookie).path("slots"), "PITCH", 0).path("cardId").asLong())
                .isEqualTo(originalPitch1);

        var updatedAlt =
                json(
                        mvc.perform(
                                        put("/api/decks/" + altDeckId)
                                                .cookie(cookie)
                                                .contentType("application/json")
                                                .content(
                                                        mapper.writeValueAsString(
                                                                Map.of(
                                                                        "name",
                                                                        "Speedball v2",
                                                                        "slots",
                                                                        swappedSlots,
                                                                        "activate",
                                                                        true))))
                                .andExpect(status().isOk()));
        assertThat(updatedAlt.path("name").asText()).isEqualTo("Speedball v2");

        mvc.perform(delete("/api/decks/" + altDeckId).cookie(cookie))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_LOADOUT"));

        var afterDelete =
                json(
                        mvc.perform(delete("/api/decks/" + starterDeckId).cookie(cookie))
                                .andExpect(status().isOk()));
        assertThat(afterDelete.path("decks")).hasSize(1);
        assertThat(afterDelete.path("decks").get(0).path("id").asLong()).isEqualTo(altDeckId);
    }

    @Test
    void backfillsLegacyFourBatterStarterAccountToEightBatters() throws Exception {
        long legacyId = users.insert("legacyuser", "unused");
        Cookie cookie = session(legacyId);
        restore(cookie);

        // Simulate an account created before the 8-batter update: keep only 4 batters and 4 batter
        // slots.
        var fullSlots = loadout(cookie).path("slots");
        var removedBatterIds =
                entries(fullSlots)
                        .filter(
                                s ->
                                        "BATTER".equals(s.path("slotType").asText())
                                                && s.path("slotIndex").asInt() >= 4)
                        .map(s -> s.path("cardId").asLong())
                        .toList();
        assertThat(removedBatterIds).hasSize(4);
        for (long cardId : removedBatterIds) {
            jdbc.update(
                    "DELETE FROM user_loadout_slots WHERE user_id = ? AND card_id = ?",
                    legacyId,
                    cardId);
            jdbc.update("DELETE FROM user_deck_slots WHERE card_id = ?", cardId);
            jdbc.update(
                    "DELETE FROM user_cards WHERE user_id = ? AND card_id = ?", legacyId, cardId);
        }

        restore(cookie);
        var fixedLoadout = loadout(cookie);
        assertThat(
                        entries(fixedLoadout.path("slots"))
                                .filter(s -> "BATTER".equals(s.path("slotType").asText()))
                                .count())
                .isEqualTo(8);

        var fixedDecks =
                json(mvc.perform(get("/api/decks").cookie(cookie)).andExpect(status().isOk()));
        assertThat(
                        entries(fixedDecks.path("decks").get(0).path("slots"))
                                .filter(s -> "BATTER".equals(s.path("slotType").asText()))
                                .count())
                .isEqualTo(8);
    }

    private void invalid(Cookie cookie, JsonNode slots) throws Exception {
        mvc.perform(
                        put("/api/loadout")
                                .cookie(cookie)
                                .contentType("application/json")
                                .content(mapper.writeValueAsString(Map.of("slots", slots))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_LOADOUT"));
    }

    private ObjectNode slot(JsonNode slots, String type, int index) {
        return (ObjectNode)
                entries(slots)
                        .filter(
                                node ->
                                        type.equals(node.path("slotType").asText())
                                                && index == node.path("slotIndex").asInt())
                        .findFirst()
                        .orElseThrow();
    }

    private static Stream<JsonNode> entries(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false);
    }

    private void restore(Cookie cookie) {
        try {
            mvc.perform(get("/api/auth/me").cookie(cookie)).andExpect(status().isOk());
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private Cookie session(long userId) {
        String token = "%064x".formatted(userId);
        sessions.insert(
                new Session(token, userId, "127.0.0.1", "test", Instant.now().plusSeconds(600)));
        return new Cookie("DD_SESSION", token);
    }

    private int grants(long userId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_cards WHERE user_id = ?", Integer.class, userId);
    }

    private JsonNode loadout(Cookie cookie) throws Exception {
        return json(mvc.perform(get("/api/loadout").cookie(cookie)).andExpect(status().isOk()));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
