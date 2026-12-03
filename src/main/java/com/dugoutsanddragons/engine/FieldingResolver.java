package com.dugoutsanddragons.engine;

import com.dugoutsanddragons.model.BattedBallTelemetry;
import com.dugoutsanddragons.model.PlayPayload.SpecialRule;
import com.dugoutsanddragons.model.SignatureTrait;
import com.dugoutsanddragons.model.StadiumPayload;

public final class FieldingResolver {
    private static final double CORNER_X = 285 * Math.sin(Math.toRadians(28));
    private static final double CORNER_Y = 285 * Math.cos(Math.toRadians(28));
    private final DiceRoller dice;

    public FieldingResolver(DiceRoller dice) {
        this.dice = dice;
    }

    public enum Outcome {
        HOME_RUN, SINGLE, DOUBLE, TRIPLE, SACRIFICE_BUNT, DOUBLE_PLAY,
        GROUNDOUT, LINEOUT, SACRIFICE_FLY, FLYOUT, POPOUT
    }

    public record Situation(int batterEffectiveDex, int defenseAvgDexMod, int outs,
                            boolean runnerOnFirst, boolean runnerOnThird,
                            SpecialRule offensePlay, SpecialRule defensePlay,
                            SignatureTrait stadiumTrait) {
    }

    public Outcome resolve(BattedBallTelemetry ball, StadiumPayload stadium, Situation situation) {
        double wallDistance = stadium.getWallDistance(ball.sprayAngleDeg());
        double wallHeight = stadium.getWallHeight(ball.sprayAngleDeg());
        double nearest = nearestOutfielder(ball.landingXFt(), ball.landingYFt());
        int batterDexMod = CardStatsCalculator.modifier(situation.batterEffectiveDex());
        if (ball.carryDistanceFt() >= wallDistance) {
            if (ball.heightAtWallFt() > wallHeight) {
                return Outcome.HOME_RUN;
            }
            if (situation.stadiumTrait() == SignatureTrait.WALL_CAROM
                    && ball.sprayAngleDeg() <= -15 && situation.batterEffectiveDex() < 14) {
                return Outcome.SINGLE;
            }
            return batterDexMod >= 3 && nearest >= 70 ? Outcome.TRIPLE : Outcome.DOUBLE;
        }
        if (ball.launchAngleDeg() < 10) {
            return resolveGrounder(ball.exitVelocityMph(), stadium, situation, batterDexMod);
        }
        if (ball.launchAngleDeg() < 25) {
            double radius = Math.max(0, 35 + 3.0 * situation.defenseAvgDexMod()) * stadium.outfieldRangeMod();
            return nearest <= radius ? Outcome.LINEOUT : gapHit(ball.carryDistanceFt());
        }
        if (ball.launchAngleDeg() < 55) {
            double radius = Math.max(0, 65 + 5.0 * situation.defenseAvgDexMod()) * stadium.outfieldRangeMod();
            if (nearest <= radius) {
                return situation.runnerOnThird() && situation.outs() < 2 && ball.carryDistanceFt() >= 230
                        ? Outcome.SACRIFICE_FLY : Outcome.FLYOUT;
            }
            return ball.carryDistanceFt() >= 325 && batterDexMod >= 2
                    ? Outcome.TRIPLE : gapHit(ball.carryDistanceFt());
        }
        return Outcome.POPOUT;
    }

    private Outcome resolveGrounder(double exitVelocity, StadiumPayload stadium,
                                    Situation situation, int batterDexMod) {
        if (situation.offensePlay() == SpecialRule.BUNT) {
            return batterDexMod >= 3 && dice.rollD20() + batterDexMod >= 16
                    ? Outcome.SINGLE : Outcome.SACRIFICE_BUNT;
        }
        int speedMod = Math.floorDiv((int) Math.floor(exitVelocity * stadium.groundballSpeedMod()) - 75, 10);
        int infieldIn = situation.defensePlay() == SpecialRule.INFIELD_IN ? 2 : 0;
        if (dice.rollD20() + batterDexMod + speedMod > 13 + situation.defenseAvgDexMod() + infieldIn) {
            return Outcome.SINGLE;
        }
        if (situation.runnerOnFirst() && situation.outs() < 2 && exitVelocity >= 75
                && situation.offensePlay() != SpecialRule.HIT_AND_RUN
                && dice.rollD20() + situation.defenseAvgDexMod() >= 11 + batterDexMod) {
            return Outcome.DOUBLE_PLAY;
        }
        return Outcome.GROUNDOUT;
    }

    private static Outcome gapHit(double carry) {
        return carry >= 260 ? Outcome.DOUBLE : Outcome.SINGLE;
    }

    private static double nearestOutfielder(double x, double y) {
        return Math.min(Math.hypot(x, y - 315),
                Math.hypot(Math.abs(x) - CORNER_X, y - CORNER_Y));
    }
}
