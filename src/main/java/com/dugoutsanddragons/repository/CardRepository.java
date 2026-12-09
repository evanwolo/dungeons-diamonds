package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

@Repository
public class CardRepository {
    public enum Source {
        BASIC_GRANT,
        STARTER,
        MATCH_REWARD
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public CardRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public List<Card> findOwned(long userId) {
        return jdbc.query(
                """
                SELECT c.* FROM cards c
                WHERE EXISTS (SELECT 1 FROM user_cards uc WHERE uc.card_id = c.id AND uc.user_id = ?)
                ORDER BY c.id
                """,
                this::map,
                userId);
    }

    public boolean hasOwned(long userId) {
        return Boolean.TRUE.equals(
                jdbc.query(
                        "SELECT id FROM user_cards WHERE user_id = ? LIMIT 1 FOR UPDATE",
                        ResultSet::next,
                        userId));
    }

    public List<Card> findSeedCards(String setCode, CardOrigin origin) {
        return jdbc.query(
                "SELECT * FROM cards WHERE set_code = ? AND origin = ? ORDER BY id",
                this::map,
                setCode,
                origin.name());
    }

    public long insert(Card card) {
        String payload = writePayload(card.payload());
        var keys = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    var statement =
                            connection.prepareStatement(
                                    """
                    INSERT INTO cards (card_type, rarity, origin, set_code, generation_seed, name,
                                       loadout_cost, trait_code, payload_json)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                                    new String[] {"id"});
                    statement.setString(1, card.cardType().name());
                    statement.setString(2, card.rarity().name());
                    statement.setString(3, card.origin().name());
                    statement.setString(4, card.setCode());
                    statement.setObject(5, card.generationSeed());
                    statement.setString(6, card.name());
                    statement.setInt(7, card.loadoutCost());
                    statement.setString(
                            8, card.traitCode() == null ? null : card.traitCode().name());
                    statement.setString(9, payload);
                    return statement;
                },
                keys);
        return Objects.requireNonNull(keys.getKey(), "Card insert did not return an id.")
                .longValue();
    }

    public void grant(long userId, long cardId, Source source) {
        jdbc.update(
                "INSERT INTO user_cards (user_id, card_id, source) VALUES (?, ?, ?)",
                userId,
                cardId,
                source.name());
    }

    public void grantReward(long userId, long cardId, long gameId) {
        jdbc.update(
                "INSERT INTO user_cards (user_id, card_id, source, reward_game_id) VALUES (?, ?, ?, ?)",
                userId,
                cardId,
                Source.MATCH_REWARD.name(),
                gameId);
    }

    public List<Card> findRewards(long gameId, long userId) {
        return jdbc.query(
                """
                SELECT c.* FROM user_cards u JOIN cards c ON c.id = u.card_id
                WHERE u.reward_game_id = ? AND u.user_id = ? AND u.source = ? ORDER BY u.id
                """,
                this::map,
                gameId,
                userId,
                Source.MATCH_REWARD.name());
    }

    public List<Card> findMatchCards(long gameId) {
        return jdbc.query(
                """
                SELECT c.* FROM cards c WHERE c.id IN (
                    SELECT stadium_card_id FROM games WHERE id = ?
                    UNION SELECT card_id FROM game_rosters WHERE game_id = ?
                    UNION SELECT card_id FROM game_tactical_cards WHERE game_id = ?
                )
                """,
                this::map,
                gameId,
                gameId,
                gameId);
    }

    private Card map(ResultSet row, int rowNumber) throws SQLException {
        CardType type = CardType.valueOf(row.getString("card_type"));
        String trait = row.getString("trait_code");
        return new Card(
                row.getLong("id"),
                type,
                CardRarity.valueOf(row.getString("rarity")),
                CardOrigin.valueOf(row.getString("origin")),
                row.getString("set_code"),
                row.getObject("generation_seed", Long.class),
                row.getString("name"),
                row.getInt("loadout_cost"),
                trait == null ? null : SignatureTrait.valueOf(trait),
                readPayload(type, row.getString("payload_json")));
    }

    private Card.Payload readPayload(CardType type, String payload) {
        Class<? extends Card.Payload> target =
                switch (type) {
                    case BATTER -> BatterPayload.class;
                    case PITCHER -> PitcherPayload.class;
                    case PITCH -> PitchPayload.class;
                    case EQUIPMENT -> EquipmentPayload.class;
                    case PLAY -> PlayPayload.class;
                    case STADIUM -> StadiumPayload.class;
                };
        try {
            JsonNode tree = mapper.readTree(payload);
            // H2 stores a SQL string in a JSON column as a JSON string; MySQL stores the object.
            if (tree.isTextual()) tree = mapper.readTree(tree.textValue());
            return mapper.treeToValue(tree, target);
        } catch (JacksonException invalid) {
            throw new IllegalStateException("Invalid stored " + type + " payload.", invalid);
        }
    }

    private String writePayload(Card.Payload payload) {
        try {
            return mapper.writeValueAsString(payload);
        } catch (JacksonException invalid) {
            throw new IllegalStateException("Unable to serialize card payload.", invalid);
        }
    }
}
