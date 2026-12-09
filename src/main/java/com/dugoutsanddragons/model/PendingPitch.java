package com.dugoutsanddragons.model;

import com.dugoutsanddragons.model.PitchPayload.PitchClass;

public record PendingPitch(
        long pitchCardId,
        long playCardId,
        PitchClass pitchClass,
        double velocityMph,
        int spinRpm,
        double effectiveBreakIn,
        Zone zone,
        int row,
        int column,
        int commandDie,
        int commandTotal,
        int zoneStuffMod,
        int fatiguePenalty) {
    public enum Zone {
        HEART,
        SHADOW,
        DOTTED,
        CHASE,
        BALL,
        WILD_PITCH
    }
}
