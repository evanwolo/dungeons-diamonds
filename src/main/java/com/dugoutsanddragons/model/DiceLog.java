package com.dugoutsanddragons.model;

public record DiceLog(
        Integer commandDie,
        Integer commandTotal,
        Integer stuffDie,
        Integer stuffScore,
        Integer swingDie,
        Integer swingScore,
        Integer batterTakeDie,
        Integer pitcherTakeDie,
        Integer stealRunnerDie,
        Integer stealDefenseDie) {}
