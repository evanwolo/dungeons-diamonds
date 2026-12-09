package com.dugoutsanddragons.model;

import java.util.List;

public record BatterPayload(
        int str,
        int dex,
        int con,
        int intStat,
        int wis,
        int cha,
        Handedness handedness,
        double baseSpeedFtPerSec,
        int equipmentSlots,
        List<CardAffix> affixes)
        implements Card.Payload {
    public BatterPayload {
        affixes = List.copyOf(affixes);
    }

    public enum Handedness {
        L,
        R,
        S
    }
}
