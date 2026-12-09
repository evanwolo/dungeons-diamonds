package com.dugoutsanddragons.model;

import java.util.List;

public record PitcherPayload(
        int str,
        int dex,
        int con,
        int intStat,
        int wis,
        int cha,
        BatterPayload.Handedness handedness,
        int maxStamina,
        int arsenalSlots,
        int equipmentSlots,
        List<CardAffix> affixes)
        implements Card.Payload {
    public PitcherPayload {
        affixes = List.copyOf(affixes);
    }
}
