package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.GameState;
import java.sql.ResultSet;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class GameRepository {
    private final JdbcTemplate jdbc;

    public GameRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean hasActiveGame(long userId) {
        return Boolean.TRUE.equals(jdbc.query("""
                SELECT id FROM games WHERE status = ? AND (home_user_id = ? OR away_user_id = ?) LIMIT 1
                """, ResultSet::next, "ACTIVE", userId, userId));
    }

    public long insertMatch(long homeUserId, long awayUserId, long stadiumCardId, int innings) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO games (home_user_id, away_user_id, stadium_card_id, total_innings, status)
                    VALUES (?, ?, ?, ?, ?)
                    """, new String[]{"id"});
            statement.setLong(1, homeUserId);
            statement.setLong(2, awayUserId);
            statement.setLong(3, stadiumCardId);
            statement.setInt(4, innings);
            statement.setString(5, "ACTIVE");
            return statement;
        }, keys);
        return Objects.requireNonNull(keys.getKey(), "Match insert did not return an id.").longValue();
    }

    public void insertInitialState(GameState state) {
        jdbc.update("""
                INSERT INTO game_state (game_id, turn_number, inning, half, outs, balls, strikes, home_score,
                    away_score, current_turn_user_id, turn_phase, home_batter_idx, away_batter_idx,
                    home_pitcher_stamina, away_pitcher_stamina, home_called_shot_used, away_called_shot_used)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, state.gameId(), state.turnNumber(), state.inning(), state.half().name(), state.outs(), state.balls(),
                state.strikes(), state.homeScore(), state.awayScore(), state.currentTurnUserId(), state.phase().name(),
                state.home().batterIndex(), state.away().batterIndex(), state.home().pitcherStamina(),
                state.away().pitcherStamina(), state.home().calledShotUsed(), state.away().calledShotUsed());
    }

    public void insertRosterSlot(long gameId, long userId, String type, int index, long cardId, Long attachment) {
        jdbc.update("""
                INSERT INTO game_rosters (game_id, user_id, slot_type, slot_index, card_id, attached_to_card_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, gameId, userId, type, index, cardId, attachment);
    }

    public void insertTacticalCard(long gameId, long userId, long cardId, String zone, int order) {
        jdbc.update("""
                INSERT INTO game_tactical_cards (game_id, user_id, card_id, zone, draw_order)
                VALUES (?, ?, ?, ?, ?)
                """, gameId, userId, cardId, zone, order);
    }
}
