package com.dugoutsanddragons.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Repository
public class ChallengeRepository {
    public record ChallengeRow(
            long id,
            long challengerId,
            String challengerUsername,
            long challengedId,
            String challengedUsername,
            String status,
            Instant createdAt) {}

    private static final String SELECT =
            """
            SELECT c.id, c.challenger_id, sender.username AS challenger_username,
                   c.challenged_id, recipient.username AS challenged_username, c.status, c.created_at
            FROM challenges c
            JOIN users sender ON sender.id = c.challenger_id
            JOIN users recipient ON recipient.id = c.challenged_id
            """;
    private final JdbcTemplate jdbc;

    public ChallengeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ChallengeRow> find(long id) {
        return jdbc.query(SELECT + " WHERE c.id = ?", this::map, id).stream().findFirst();
    }

    public List<ChallengeRow> pendingFor(long userId) {
        return jdbc.query(
                SELECT
                        + """
                 WHERE c.status = ? AND (c.challenger_id = ? OR c.challenged_id = ?) ORDER BY c.id
                """,
                this::map,
                "PENDING",
                userId,
                userId);
    }

    public boolean hasPendingBetween(long first, long second) {
        return Boolean.TRUE.equals(
                jdbc.query(
                        """
                SELECT id FROM challenges
                WHERE status = ? AND ((challenger_id = ? AND challenged_id = ?)
                                  OR (challenger_id = ? AND challenged_id = ?))
                LIMIT 1
                """,
                        ResultSet::next,
                        "PENDING",
                        first,
                        second,
                        second,
                        first));
    }

    public long insert(long challenger, long challenged) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    var statement =
                            connection.prepareStatement(
                                    "INSERT INTO challenges (challenger_id, challenged_id, status) VALUES (?, ?, ?)",
                                    new String[] {"id"});
                    statement.setLong(1, challenger);
                    statement.setLong(2, challenged);
                    statement.setString(3, "PENDING");
                    return statement;
                },
                keys);
        return Objects.requireNonNull(keys.getKey(), "Challenge insert did not return an id.")
                .longValue();
    }

    public boolean respond(long challengeId, String status) {
        return jdbc.update(
                        "UPDATE challenges SET status = ?, responded_at = CURRENT_TIMESTAMP WHERE id = ? AND status = ?",
                        status,
                        challengeId,
                        "PENDING")
                == 1;
    }

    public void cancelOtherPending(long acceptedId, long first, long second) {
        jdbc.update(
                """
                UPDATE challenges SET status = ?, responded_at = CURRENT_TIMESTAMP
                WHERE status = ? AND id <> ? AND (challenger_id IN (?, ?) OR challenged_id IN (?, ?))
                """,
                "CANCELLED",
                "PENDING",
                acceptedId,
                first,
                second,
                first,
                second);
    }

    private ChallengeRow map(ResultSet row, int index) throws SQLException {
        return new ChallengeRow(
                row.getLong("id"),
                row.getLong("challenger_id"),
                row.getString("challenger_username"),
                row.getLong("challenged_id"),
                row.getString("challenged_username"),
                row.getString("status"),
                row.getTimestamp("created_at").toInstant());
    }
}
