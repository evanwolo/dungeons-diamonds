package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.Session;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SessionRepository {
    private final JdbcTemplate jdbcTemplate;

    public SessionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insert(Session session) {
        jdbcTemplate.update("INSERT INTO sessions (token, user_id, ip_address, user_agent, expires_at) VALUES (?, ?, ?, ?, ?)",
                storageKey(session.token()), session.userId(), session.ipAddress(), session.userAgent(), session.expiresAt());
    }

    public Optional<Session> findValid(String token, Instant now) {
        return jdbcTemplate.query("SELECT token, user_id, ip_address, user_agent, expires_at FROM sessions WHERE token = ? AND expires_at > ?",
                rs -> rs.next() ? Optional.of(new Session(rs.getString("token"), rs.getLong("user_id"), rs.getString("ip_address"),
                        rs.getString("user_agent"), rs.getTimestamp("expires_at").toInstant())) : Optional.empty(), storageKey(token), now);
    }

    public void delete(String token) {
        jdbcTemplate.update("DELETE FROM sessions WHERE token = ?", storageKey(token));
    }

    public void purgeExpired(Instant now) {
        jdbcTemplate.update("DELETE FROM sessions WHERE expires_at <= ?", now);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void migrateLegacyTokens() {
        purgeExpired(Instant.now());
        while (true) {
            var legacy = jdbcTemplate.queryForList(
                    "SELECT token FROM sessions WHERE token NOT LIKE '!%' LIMIT 256", String.class);
            if (legacy.isEmpty()) return;
            jdbcTemplate.batchUpdate("UPDATE sessions SET token = ? WHERE token = ?", legacy, legacy.size(),
                    (statement, token) -> {
                        statement.setString(1, storageKey(token));
                        statement.setString(2, token);
                    });
        }
    }

    private static String storageKey(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            // Hex avoids case-folding collisions under the existing MySQL collation.
            return "!" + HexFormat.of().formatHex(digest).substring(0, 63);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
