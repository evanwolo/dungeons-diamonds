package com.dugoutsanddragons.repository;

import java.sql.ResultSet;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LoadoutRepository {
    public record SlotRow(String slotType, int slotIndex, long cardId, Long attachedToCardId) {}

    private final JdbcTemplate jdbc;

    public LoadoutRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean lockUser(long userId) {
        return Boolean.TRUE.equals(jdbc.query("SELECT id FROM users WHERE id = ? FOR UPDATE",
                ResultSet::next, userId));
    }

    public List<SlotRow> find(long userId) {
        return jdbc.query("""
                SELECT slot_type, slot_index, card_id, attached_to_card_id FROM user_loadout_slots
                WHERE user_id = ? ORDER BY slot_type, slot_index
                """, (row, index) -> new SlotRow(row.getString("slot_type"),
                        row.getInt("slot_index"), row.getLong("card_id"),
                        row.getObject("attached_to_card_id", Long.class)), userId);
    }

    public void replace(long userId, List<SlotRow> slots) {
        jdbc.update("DELETE FROM user_loadout_slots WHERE user_id = ?", userId);
        for (SlotRow slot : slots) {
            jdbc.update("""
                    INSERT INTO user_loadout_slots (user_id, slot_type, slot_index, card_id, attached_to_card_id)
                    VALUES (?, ?, ?, ?, ?)
                    """, userId, slot.slotType(), slot.slotIndex(), slot.cardId(), slot.attachedToCardId());
        }
    }
}
