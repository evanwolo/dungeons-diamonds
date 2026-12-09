package com.dugoutsanddragons.model;

import com.dugoutsanddragons.model.PitchPayload.PitchClass;

import java.util.List;

public record GameState(
        long gameId,
        int turnNumber,
        int inning,
        Half half,
        int totalInnings,
        int outs,
        int balls,
        int strikes,
        int homeScore,
        int awayScore,
        Bases bases,
        long currentTurnUserId,
        Phase phase,
        PendingPitch pendingPitch,
        Long lastPitchCardId,
        PitchClass lastPitchClass,
        TeamState home,
        TeamState away,
        Status status,
        Long winnerUserId) {
    public enum Half {
        TOP,
        BOTTOM
    }

    public enum Phase {
        AWAITING_PITCH,
        AWAITING_SWING,
        FINISHED
    }

    public enum Status {
        ACTIVE,
        FINISHED,
        CONCEDED
    }

    public record Bases(Long first, Long second, Long third) {
        public static final Bases EMPTY = new Bases(null, null, null);
    }

    public record TeamState(
            int batterIndex,
            int pitcherStamina,
            boolean calledShotUsed,
            List<Card> deck,
            List<Card> hand,
            List<Card> discard) {
        public TeamState {
            deck = List.copyOf(deck);
            hand = List.copyOf(hand);
            discard = List.copyOf(discard);
        }
    }
}
