package com.dugoutsanddragons.model;

public record PlayPayload(
        Side side,
        Tier tier,
        String playCode,
        int contactMod,
        double evModMph,
        double laBiasDeg,
        int commandMod,
        int stuffMod,
        SpecialRule specialRule)
        implements Card.Payload {
    public enum Side {
        OFFENSE,
        DEFENSE
    }

    public enum Tier {
        BASIC,
        TACTICAL
    }

    public enum SpecialRule {
        STEAL,
        HIT_AND_RUN,
        BUNT,
        INFIELD_IN,
        PITCHOUT,
        MOUND_VISIT
    }
}
