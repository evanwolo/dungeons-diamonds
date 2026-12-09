package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.BattedBallTelemetry;
import com.dugoutsanddragons.model.DiceLog;
import com.dugoutsanddragons.model.GameEvent;
import com.dugoutsanddragons.model.GameState.Half;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

@Repository
public class GameEventRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public GameEventRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public void append(GameEvent event) {
        jdbc.update(
                """
                INSERT INTO game_events (game_id, turn_number, inning, half, actor_user_id, outcome_code,
                                         outcome_text, dice_log_json, telemetry_json)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                event.gameId(),
                event.turnNumber(),
                event.inning(),
                event.half().name(),
                event.actorUserId(),
                event.outcomeCode(),
                event.outcomeText(),
                write(event.diceLog()),
                write(event.telemetry()));
    }

    public List<GameEvent> recent(long gameId, int limit) {
        return jdbc.query(
                """
                SELECT * FROM game_events WHERE game_id = ? ORDER BY turn_number DESC, id DESC LIMIT ?
                """,
                (row, index) ->
                        new GameEvent(
                                gameId,
                                row.getInt("turn_number"),
                                row.getInt("inning"),
                                Half.valueOf(row.getString("half")),
                                row.getLong("actor_user_id"),
                                row.getString("outcome_code"),
                                row.getString("outcome_text"),
                                read(row.getString("dice_log_json"), DiceLog.class),
                                read(row.getString("telemetry_json"), BattedBallTelemetry.class)),
                gameId,
                limit);
    }

    private String write(Object value) {
        if (value == null) return null;
        try {
            return mapper.writeValueAsString(value);
        } catch (JacksonException invalid) {
            throw new IllegalStateException("Unable to serialize game event.", invalid);
        }
    }

    private <T> T read(String json, Class<T> target) {
        if (json == null) return null;
        try {
            var tree = mapper.readTree(json);
            if (tree.isTextual()) tree = mapper.readTree(tree.textValue());
            return mapper.treeToValue(tree, target);
        } catch (JacksonException invalid) {
            throw new IllegalStateException("Invalid stored game event.", invalid);
        }
    }
}
