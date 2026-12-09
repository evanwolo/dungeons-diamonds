package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.Session;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class SessionRepository {
    private final JdbcTemplate jdbcTemplate;

    public SessionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insert(Session session) {
        jdbcTemplate.update(
                "INSERT INTO sessions (token, user_id, ip_address, user_agent, expires_at) VALUES (?, ?, ?, ?, ?)",
                storageKey(session.token()),
                session.userId(),
                session.ipAddress(),
                session.userAgent(),
                session.expiresAt());
    }

    public Optional<Session> findValid(String token, Instant now) {
        return jdbcTemplate.query(
                "SELECT token, user_id, ip_address, user_agent, expires_at FROM sessions WHERE token = ? AND expires_at > ?",
                rs ->
                        rs.next()
                                ? Optional.of(
                                        new Session(
                                                rs.getString("token"),
                                                rs.getLong("user_id"),
                                                rs.getString("ip_address"),
                                                rs.getString("user_agent"),
                                                rs.getTimestamp("expires_at").toInstant()))
                                : Optional.empty(),
                storageKey(token),
                now);
    }

    public Map<String, Long> findValidUserIds(Collection<String> tokens, Instant now) {
        Map<String, String> keyToToken = new HashMap<>();
        for (String token : tokens) {
            if (token != null && !token.isBlank()) {
                keyToToken.put(storageKey(token), token);
            }
        }
        if (keyToToken.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> valid = new HashMap<>(keyToToken.size());
        List<String> keys = new ArrayList<>(keyToToken.keySet());
        for (int start = 0; start < keys.size(); start += 500) {
            List<String> chunk = keys.subList(start, Math.min(start + 500, keys.size()));
            String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
            Object[] args = new Object[chunk.size() + 1];
            args[0] = now;
            for (int i = 0; i < chunk.size(); i++) {
                args[i + 1] = chunk.get(i);
            }
            jdbcTemplate.query(
                    "SELECT token, user_id FROM sessions WHERE expires_at > ? AND token IN ("
                            + placeholders
                            + ")",
                    rs -> {
                        String rawToken = keyToToken.get(rs.getString("token"));
                        if (rawToken != null) {
                            valid.put(rawToken, rs.getLong("user_id"));
                        }
                    },
                    args);
        }
        return valid;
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
            var legacy =
                    jdbcTemplate.queryForList(
                            "SELECT token FROM sessions WHERE token NOT LIKE ? LIMIT ?",
                            String.class,
                            "!%",
                            256);
            if (legacy.isEmpty()) return;
            jdbcTemplate.batchUpdate(
                    "UPDATE sessions SET token = ? WHERE token = ?",
                    legacy,
                    legacy.size(),
                    (statement, token) -> {
                        statement.setString(1, storageKey(token));
                        statement.setString(2, token);
                    });
        }
    }

    private static String storageKey(String token) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(token.getBytes(StandardCharsets.UTF_8));
            // Hex avoids case-folding collisions under the existing MySQL collation.
            return "!" + HexFormat.of().formatHex(digest).substring(0, 63);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
