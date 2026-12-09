package com.dugoutsanddragons.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;

@Repository
public class LoadoutRepository {
    public record SlotRow(String slotType, int slotIndex, long cardId, Long attachedToCardId) {}

    public record DeckRow(long id, long userId, String name, boolean active) {}

    private final JdbcTemplate jdbc;

    public LoadoutRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean lockUser(long userId) {
        return Boolean.TRUE.equals(
                jdbc.query(
                        "SELECT id FROM users WHERE id = ? FOR UPDATE", ResultSet::next, userId));
    }

    public List<SlotRow> find(long userId) {
        return jdbc.query(
                """
                SELECT slot_type, slot_index, card_id, attached_to_card_id FROM user_loadout_slots
                WHERE user_id = ? ORDER BY slot_type, slot_index
                """,
                (row, index) ->
                        new SlotRow(
                                row.getString("slot_type"),
                                row.getInt("slot_index"),
                                row.getLong("card_id"),
                                row.getObject("attached_to_card_id", Long.class)),
                userId);
    }

    public void replace(long userId, List<SlotRow> slots) {
        jdbc.update("DELETE FROM user_loadout_slots WHERE user_id = ?", userId);
        for (SlotRow slot : slots) {
            jdbc.update(
                    """
                    INSERT INTO user_loadout_slots (user_id, slot_type, slot_index, card_id, attached_to_card_id)
                    VALUES (?, ?, ?, ?, ?)
                    """,
                    userId,
                    slot.slotType(),
                    slot.slotIndex(),
                    slot.cardId(),
                    slot.attachedToCardId());
        }
    }

    public List<DeckRow> findDecks(long userId) {
        return jdbc.query(
                """
                SELECT id, user_id, name, is_active FROM user_decks
                WHERE user_id = ? ORDER BY is_active DESC, id ASC
                """,
                (row, index) ->
                        new DeckRow(
                                row.getLong("id"),
                                row.getLong("user_id"),
                                row.getString("name"),
                                row.getBoolean("is_active")),
                userId);
    }

    public Optional<DeckRow> findDeck(long userId, long deckId) {
        return jdbc
                .query(
                        """
                SELECT id, user_id, name, is_active FROM user_decks
                WHERE id = ? AND user_id = ?
                """,
                        (row, index) ->
                                new DeckRow(
                                        row.getLong("id"),
                                        row.getLong("user_id"),
                                        row.getString("name"),
                                        row.getBoolean("is_active")),
                        deckId,
                        userId)
                .stream()
                .findFirst();
    }

    public Optional<DeckRow> findActiveDeck(long userId) {
        return jdbc
                .query(
                        """
                SELECT id, user_id, name, is_active FROM user_decks
                WHERE user_id = ? AND is_active = TRUE
                """,
                        (row, index) ->
                                new DeckRow(
                                        row.getLong("id"),
                                        row.getLong("user_id"),
                                        row.getString("name"),
                                        row.getBoolean("is_active")),
                        userId)
                .stream()
                .findFirst();
    }

    public List<SlotRow> findDeckSlots(long deckId) {
        return jdbc.query(
                """
                SELECT slot_type, slot_index, card_id, attached_to_card_id FROM user_deck_slots
                WHERE deck_id = ? ORDER BY slot_type, slot_index
                """,
                (row, index) ->
                        new SlotRow(
                                row.getString("slot_type"),
                                row.getInt("slot_index"),
                                row.getLong("card_id"),
                                row.getObject("attached_to_card_id", Long.class)),
                deckId);
    }

    public long insertDeck(long userId, String name, boolean active) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    PreparedStatement statement =
                            connection.prepareStatement(
                                    "INSERT INTO user_decks (user_id, name, is_active) VALUES (?, ?, ?)",
                                    new String[] {"id"});
                    statement.setLong(1, userId);
                    statement.setString(2, name);
                    statement.setBoolean(3, active);
                    return statement;
                },
                keys);
        return keys.getKey().longValue();
    }

    public void updateDeckName(long deckId, String name) {
        jdbc.update("UPDATE user_decks SET name = ? WHERE id = ?", name, deckId);
    }

    public void setActiveDeck(long userId, long deckId) {
        jdbc.update("UPDATE user_decks SET is_active = FALSE WHERE user_id = ?", userId);
        jdbc.update(
                "UPDATE user_decks SET is_active = TRUE WHERE id = ? AND user_id = ?",
                deckId,
                userId);
    }

    public void replaceDeckSlots(long deckId, List<SlotRow> slots) {
        jdbc.update("DELETE FROM user_deck_slots WHERE deck_id = ?", deckId);
        for (SlotRow slot : slots) {
            jdbc.update(
                    """
                    INSERT INTO user_deck_slots (deck_id, slot_type, slot_index, card_id, attached_to_card_id)
                    VALUES (?, ?, ?, ?, ?)
                    """,
                    deckId,
                    slot.slotType(),
                    slot.slotIndex(),
                    slot.cardId(),
                    slot.attachedToCardId());
        }
    }

    public void deleteDeck(long userId, long deckId) {
        jdbc.update("DELETE FROM user_decks WHERE id = ? AND user_id = ?", deckId, userId);
    }
}
