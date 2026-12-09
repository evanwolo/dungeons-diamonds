package com.dugoutsanddragons.model;

import java.util.List;

public record PitchPayload(
        PitchClass pitchClass,
        double baseVeloMph,
        int baseSpinRpm,
        double hBreakIn,
        double vBreakIn,
        int staminaCost,
        PrimaryStat primaryStat,
        int stuffMod,
        int commandMod,
        List<CardAffix> affixes)
        implements Card.Payload {
    public PitchPayload {
        affixes = List.copyOf(affixes);
    }

    public enum PitchClass {
        FASTBALL,
        BREAKING,
        OFFSPEED
    }

    public enum PrimaryStat {
        STR,
        DEX,
        INT
    }
}
