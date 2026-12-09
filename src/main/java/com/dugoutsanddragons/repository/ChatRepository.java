package com.dugoutsanddragons.repository;

import com.dugoutsanddragons.model.ChatMessage;
import com.dugoutsanddragons.model.User;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Repository
public class ChatRepository {
    private final JdbcTemplate jdbc;

    public ChatRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<ChatMessage> findRecentLobby(int limit) {
        return recent("LOBBY", null, limit);
    }

    public void purgeBefore(Instant cutoff) {
        jdbc.update("DELETE FROM chat_messages WHERE created_at < ?", Timestamp.from(cutoff));
    }

    public List<ChatMessage> recent(String room, Long gameId, int limit) {
        var newestFirst =
                jdbc.query(
                        """
                SELECT m.id, m.room_type, m.game_id, m.user_id, u.username, m.message, m.created_at
                FROM chat_messages m JOIN users u ON u.id = m.user_id
                WHERE m.room_type = ? AND (m.game_id = ? OR (m.game_id IS NULL AND ? IS NULL)) ORDER BY m.id DESC LIMIT ?
                """,
                        (row, index) ->
                                new ChatMessage(
                                        row.getLong("id"),
                                        row.getString("room_type"),
                                        row.getObject("game_id", Long.class),
                                        row.getLong("user_id"),
                                        row.getString("username"),
                                        row.getString("message"),
                                        row.getTimestamp("created_at").toInstant()),
                        room,
                        gameId,
                        gameId,
                        limit);
        return List.copyOf(newestFirst.reversed());
    }

    public ChatMessage insertMessage(String room, Long gameId, User author, String message) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    var statement =
                            connection.prepareStatement(
                                    "INSERT INTO chat_messages (room_type, game_id, user_id, message) VALUES (?, ?, ?, ?)",
                                    new String[] {"id"});
                    statement.setString(1, room);
                    statement.setObject(2, gameId, java.sql.Types.BIGINT);
                    statement.setLong(3, author.id());
                    statement.setString(4, message);
                    return statement;
                },
                keys);
        long id =
                Objects.requireNonNull(keys.getKey(), "Chat insert did not return an id.")
                        .longValue();
        Timestamp createdAt =
                jdbc.queryForObject(
                        "SELECT created_at FROM chat_messages WHERE id = ?", Timestamp.class, id);
        return new ChatMessage(
                id,
                room,
                gameId,
                author.id(),
                author.username(),
                message,
                Objects.requireNonNull(createdAt).toInstant());
    }
}
