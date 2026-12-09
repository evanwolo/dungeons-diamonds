package com.dugoutsanddragons.model;

import java.util.List;

public record EquipmentPayload(
        SlotTarget slotTarget,
        StatBonuses statBonuses,
        double evBonusMph,
        int spinBonusRpm,
        int contactBonus,
        int commandBonus,
        int staminaCostDelta,
        List<CardAffix> affixes)
        implements Card.Payload {
    public EquipmentPayload {
        affixes = List.copyOf(affixes);
    }

    public enum SlotTarget {
        BATTER,
        PITCHER,
        ANY
    }

    public record StatBonuses(int str, int dex, int con, int intStat, int wis, int cha) {}
}
