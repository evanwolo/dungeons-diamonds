package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.GameState;
import com.dugoutsanddragons.model.PendingPitch;
import com.dugoutsanddragons.model.PitchPayload.PitchClass;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Repository
public class GameRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public GameRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public record GameRow(
            long id,
            long homeUserId,
            long awayUserId,
            long stadiumCardId,
            int totalInnings,
            GameState.Status status,
            Long winnerUserId) {}

    public record RosterSlot(
            long userId, String slotType, int slotIndex, long cardId, Long attachedToCardId) {}

    public record TacticalCard(long userId, long cardId, String zone) {}

    public Optional<GameRow> findGame(long id) {
        return jdbc
                .query(
                        """
                SELECT id, home_user_id, away_user_id, stadium_card_id, total_innings, status, winner_user_id
                FROM games WHERE id = ?
                """,
                        (row, index) ->
                                new GameRow(
                                        row.getLong("id"),
                                        row.getLong("home_user_id"),
                                        row.getLong("away_user_id"),
                                        row.getLong("stadium_card_id"),
                                        row.getInt("total_innings"),
                                        GameState.Status.valueOf(row.getString("status")),
                                        row.getObject("winner_user_id", Long.class)),
                        id)
                .stream()
                .findFirst();
    }

    public void lockState(long id) {
        if (!Boolean.TRUE.equals(
                jdbc.query(
                        "SELECT * FROM game_state WHERE game_id = ? FOR UPDATE",
                        ResultSet::next,
                        id))) {
            throw new IllegalStateException("Game state was not initialized.");
        }
    }

    public GameState findState(GameRow game) {
        return jdbc.queryForObject(
                "SELECT * FROM game_state WHERE game_id = ?",
                (row, index) -> {
                    String lastPitch = row.getString("last_pitch_class");
                    return new GameState(
                            game.id(),
                            row.getInt("turn_number"),
                            row.getInt("inning"),
                            GameState.Half.valueOf(row.getString("half")),
                            game.totalInnings(),
                            row.getInt("outs"),
                            row.getInt("balls"),
                            row.getInt("strikes"),
                            row.getInt("home_score"),
                            row.getInt("away_score"),
                            new GameState.Bases(
                                    row.getObject("runner_1b_card_id", Long.class),
                                    row.getObject("runner_2b_card_id", Long.class),
                                    row.getObject("runner_3b_card_id", Long.class)),
                            row.getLong("current_turn_user_id"),
                            game.status() == GameState.Status.ACTIVE
                                    ? GameState.Phase.valueOf(row.getString("turn_phase"))
                                    : GameState.Phase.FINISHED,
                            readPending(row.getString("pending_pitch_json")),
                            row.getObject("last_pitch_card_id", Long.class),
                            lastPitch == null ? null : PitchClass.valueOf(lastPitch),
                            readTeam(row, "home"),
                            readTeam(row, "away"),
                            game.status(),
                            game.winnerUserId());
                },
                game.id());
    }

    private GameState.TeamState readTeam(ResultSet row, String side) throws SQLException {
        return new GameState.TeamState(
                row.getInt(side + "_batter_idx"),
                row.getInt(side + "_pitcher_stamina"),
                row.getBoolean(side + "_called_shot_used"),
                List.of(),
                List.of(),
                List.of());
    }

    public List<RosterSlot> findRoster(long gameId) {
        return jdbc.query(
                """
                SELECT user_id, slot_type, slot_index, card_id, attached_to_card_id
                FROM game_rosters WHERE game_id = ? ORDER BY user_id, slot_type, slot_index
                """,
                (row, index) ->
                        new RosterSlot(
                                row.getLong("user_id"),
                                row.getString("slot_type"),
                                row.getInt("slot_index"),
                                row.getLong("card_id"),
                                row.getObject("attached_to_card_id", Long.class)),
                gameId);
    }

    public List<TacticalCard> findTactics(long gameId) {
        return jdbc.query(
                """
                SELECT user_id, card_id, zone FROM game_tactical_cards WHERE game_id = ? ORDER BY draw_order, id
                """,
                (row, index) ->
                        new TacticalCard(
                                row.getLong("user_id"),
                                row.getLong("card_id"),
                                row.getString("zone")),
                gameId);
    }

    public void saveTacticalCard(long gameId, long userId, long cardId, String zone, int order) {
        if (jdbc.update(
                        """
                UPDATE game_tactical_cards SET zone = ?, draw_order = ?
                WHERE game_id = ? AND user_id = ? AND card_id = ?
                """,
                        zone,
                        order,
                        gameId,
                        userId,
                        cardId)
                != 1) {
            throw new IllegalStateException("Tactical snapshot has an invalid assignment.");
        }
    }

    public void saveState(GameState state) {
        // games.status is authoritative for completion; game_state.turn_phase has only the two
        // active phases.
        String phase =
                state.phase() == GameState.Phase.FINISHED ? "AWAITING_PITCH" : state.phase().name();
        jdbc.update(
                """
                UPDATE game_state SET turn_number = ?, inning = ?, half = ?, outs = ?, balls = ?, strikes = ?,
                    home_score = ?, away_score = ?, runner_1b_card_id = ?, runner_2b_card_id = ?, runner_3b_card_id = ?,
                    current_turn_user_id = ?, turn_phase = ?, pending_pitch_json = ?, last_pitch_card_id = ?,
                    last_pitch_class = ?, home_batter_idx = ?, away_batter_idx = ?, home_pitcher_stamina = ?,
                    away_pitcher_stamina = ?, home_called_shot_used = ?, away_called_shot_used = ?
                WHERE game_id = ?
                """,
                state.turnNumber(),
                state.inning(),
                state.half().name(),
                state.outs(),
                state.balls(),
                state.strikes(),
                state.homeScore(),
                state.awayScore(),
                state.bases().first(),
                state.bases().second(),
                state.bases().third(),
                state.currentTurnUserId(),
                phase,
                writePending(state.pendingPitch()),
                state.lastPitchCardId(),
                state.lastPitchClass() == null ? null : state.lastPitchClass().name(),
                state.home().batterIndex(),
                state.away().batterIndex(),
                state.home().pitcherStamina(),
                state.away().pitcherStamina(),
                state.home().calledShotUsed(),
                state.away().calledShotUsed(),
                state.gameId());
    }

    public boolean finishActiveGame(long gameId, GameState.Status status, long winner) {
        return jdbc.update(
                        "UPDATE games SET status = ?, winner_user_id = ? WHERE id = ? AND status = ?",
                        status.name(),
                        winner,
                        gameId,
                        "ACTIVE")
                == 1;
    }

    public boolean hasRecentRewardedMatch(GameRow game, java.time.Instant cutoff) {
        return Boolean.TRUE.equals(
                jdbc.query(
                        """
                SELECT g.id FROM games g
                WHERE g.id <> ? AND g.updated_at >= ?
                  AND ((g.home_user_id = ? AND g.away_user_id = ?) OR (g.home_user_id = ? AND g.away_user_id = ?))
                  AND EXISTS (SELECT 1 FROM user_cards c WHERE c.reward_game_id = g.id)
                LIMIT 1
                """,
                        ResultSet::next,
                        game.id(),
                        java.sql.Timestamp.from(cutoff),
                        game.homeUserId(),
                        game.awayUserId(),
                        game.awayUserId(),
                        game.homeUserId()));
    }

    private String writePending(PendingPitch pitch) {
        if (pitch == null) return null;
        try {
            return mapper.writeValueAsString(pitch);
        } catch (JacksonException failure) {
            throw new IllegalStateException("Unable to encode pending pitch.", failure);
        }
    }

    private PendingPitch readPending(String json) {
        if (json == null) return null;
        try {
            var tree = mapper.readTree(json);
            if (tree.isTextual()) tree = mapper.readTree(tree.textValue());
            return mapper.treeToValue(tree, PendingPitch.class);
        } catch (JacksonException failure) {
            throw new IllegalStateException("Invalid stored pending pitch.", failure);
        }
    }

    public boolean hasActiveGame(long userId) {
        return Boolean.TRUE.equals(
                jdbc.query(
                        """
                SELECT id FROM games WHERE status = ? AND (home_user_id = ? OR away_user_id = ?) LIMIT 1
                """,
                        ResultSet::next,
                        "ACTIVE",
                        userId,
                        userId));
    }

    public long insertMatch(long homeUserId, long awayUserId, long stadiumCardId, int innings) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    var statement =
                            connection.prepareStatement(
                                    """
                    INSERT INTO games (home_user_id, away_user_id, stadium_card_id, total_innings, status)
                    VALUES (?, ?, ?, ?, ?)
                    """,
                                    new String[] {"id"});
                    statement.setLong(1, homeUserId);
                    statement.setLong(2, awayUserId);
                    statement.setLong(3, stadiumCardId);
                    statement.setInt(4, innings);
                    statement.setString(5, "ACTIVE");
                    return statement;
                },
                keys);
        return Objects.requireNonNull(keys.getKey(), "Match insert did not return an id.")
                .longValue();
    }

    public void insertInitialState(GameState state) {
        jdbc.update(
                """
                INSERT INTO game_state (game_id, turn_number, inning, half, outs, balls, strikes, home_score,
                    away_score, current_turn_user_id, turn_phase, home_batter_idx, away_batter_idx,
                    home_pitcher_stamina, away_pitcher_stamina, home_called_shot_used, away_called_shot_used)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                state.gameId(),
                state.turnNumber(),
                state.inning(),
                state.half().name(),
                state.outs(),
                state.balls(),
                state.strikes(),
                state.homeScore(),
                state.awayScore(),
                state.currentTurnUserId(),
                state.phase().name(),
                state.home().batterIndex(),
                state.away().batterIndex(),
                state.home().pitcherStamina(),
                state.away().pitcherStamina(),
                state.home().calledShotUsed(),
                state.away().calledShotUsed());
    }

    public void insertRosterSlot(
            long gameId, long userId, String type, int index, long cardId, Long attachment) {
        jdbc.update(
                """
                INSERT INTO game_rosters (game_id, user_id, slot_type, slot_index, card_id, attached_to_card_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                gameId,
                userId,
                type,
                index,
                cardId,
                attachment);
    }

    public void insertTacticalCard(long gameId, long userId, long cardId, String zone, int order) {
        jdbc.update(
                """
                INSERT INTO game_tactical_cards (game_id, user_id, card_id, zone, draw_order)
                VALUES (?, ?, ?, ?, ?)
                """,
                gameId,
                userId,
                cardId,
                zone,
                order);
    }
}
