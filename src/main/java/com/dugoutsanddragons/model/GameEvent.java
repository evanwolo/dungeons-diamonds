package com.dugoutsanddragons.model;

public record GameEvent(
        long gameId,
        int turnNumber,
        int inning,
        GameState.Half half,
        long actorUserId,
        String outcomeCode,
        String outcomeText,
        DiceLog diceLog,
        BattedBallTelemetry telemetry) {}
