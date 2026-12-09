package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.User;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class UserRepository {
    private final JdbcTemplate jdbcTemplate;

    public UserRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long insert(String username, String passwordHash) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(
                connection -> {
                    var statement =
                            connection.prepareStatement(
                                    "INSERT INTO users (username, password_hash) VALUES (?, ?)",
                                    new String[] {"id"});
                    statement.setString(1, username);
                    statement.setString(2, passwordHash);
                    return statement;
                },
                keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("User insert did not return an id.");
        }
        return key.longValue();
    }

    public Optional<StoredUser> findByUsername(String username) {
        return queryUser("WHERE u.username = ?", username);
    }

    public Optional<User> findById(long userId) {
        return queryUser("WHERE u.id = ?", userId).map(stored -> stored.user);
    }

    private Optional<StoredUser> queryUser(String predicate, Object value) {
        return jdbcTemplate.query(
                "SELECT u.id, u.username, u.password_hash, g.id AS active_game_id FROM users u LEFT JOIN games g ON (g.home_user_id = u.id OR g.away_user_id = u.id) AND g.status = 'ACTIVE' "
                        + predicate,
                rs ->
                        rs.next()
                                ? Optional.of(
                                        new StoredUser(
                                                new User(
                                                        rs.getLong("id"),
                                                        rs.getString("username"),
                                                        rs.getObject("active_game_id", Long.class)),
                                                rs.getString("password_hash")))
                                : Optional.empty(),
                value);
    }

    public record StoredUser(User user, String passwordHash) {}
}
