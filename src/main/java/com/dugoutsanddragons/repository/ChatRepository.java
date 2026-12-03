package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.ChatMessage;
import com.dugoutsanddragons.model.User;
import java.sql.Timestamp;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class ChatRepository {
    private final JdbcTemplate jdbc;

    public ChatRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ChatMessage insertLobbyMessage(User author, String message) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(
                    "INSERT INTO chat_messages (room_type, game_id, user_id, message) VALUES (?, NULL, ?, ?)",
                    new String[]{"id"});
            statement.setString(1, "LOBBY");
            statement.setLong(2, author.id());
            statement.setString(3, message);
            return statement;
        }, keys);
        long id = Objects.requireNonNull(keys.getKey(), "Chat insert did not return an id.").longValue();
        Timestamp createdAt = jdbc.queryForObject(
                "SELECT created_at FROM chat_messages WHERE id = ?", Timestamp.class, id);
        return new ChatMessage(id, "LOBBY", null, author.id(), author.username(), message,
                Objects.requireNonNull(createdAt).toInstant());
    }
}
