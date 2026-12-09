package com.dugoutsanddragons.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public class NonceRepository {
    private final JdbcTemplate jdbcTemplate;

    public NonceRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insert(String nonce, String ipAddress, String userAgent, Instant expiresAt) {
        jdbcTemplate.update(
                "INSERT INTO registration_nonces (nonce_token, ip_address, user_agent, expires_at) VALUES (?, ?, ?, ?)",
                nonce,
                ipAddress,
                userAgent,
                expiresAt);
    }

    public Optional<NonceRecord> findForUpdate(String nonce) {
        return jdbcTemplate.query(
                "SELECT nonce_token, ip_address, user_agent, expires_at, used FROM registration_nonces WHERE nonce_token = ? FOR UPDATE",
                rs ->
                        rs.next()
                                ? Optional.of(
                                        new NonceRecord(
                                                rs.getString("nonce_token"),
                                                rs.getString("ip_address"),
                                                rs.getString("user_agent"),
                                                rs.getTimestamp("expires_at").toInstant(),
                                                rs.getBoolean("used")))
                                : Optional.empty(),
                nonce);
    }

    public void markUsed(String nonce) {
        jdbcTemplate.update(
                "UPDATE registration_nonces SET used = TRUE WHERE nonce_token = ?", nonce);
    }

    public void purgeExpired(Instant now) {
        jdbcTemplate.update("DELETE FROM registration_nonces WHERE expires_at <= ?", now);
    }

    public record NonceRecord(
            String nonce, String ipAddress, String userAgent, Instant expiresAt, boolean used) {}
}
