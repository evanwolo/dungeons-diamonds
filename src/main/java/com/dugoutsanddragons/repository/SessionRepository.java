package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.Session;
import java.time.Instant;
import java.util.Optional;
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
                session.token(), session.userId(), session.ipAddress(), session.userAgent(), session.expiresAt());
    }

    public Optional<Session> findValid(String token, Instant now) {
        return jdbcTemplate.query("SELECT token, user_id, ip_address, user_agent, expires_at FROM sessions WHERE token = ? AND expires_at > ?",
                rs -> rs.next() ? Optional.of(new Session(rs.getString("token"), rs.getLong("user_id"), rs.getString("ip_address"),
                        rs.getString("user_agent"), rs.getTimestamp("expires_at").toInstant())) : Optional.empty(), token, now);
    }

    public void delete(String token) {
        jdbcTemplate.update("DELETE FROM sessions WHERE token = ?", token);
    }
}
