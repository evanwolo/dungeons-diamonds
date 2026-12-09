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
        HOME_RUN,
        SINGLE,
        DOUBLE,
        TRIPLE,
        SACRIFICE_BUNT,
        DOUBLE_PLAY,
        GROUNDOUT,
        LINEOUT,
        SACRIFICE_FLY,
        FLYOUT,
        POPOUT
    }

    public record FieldDefense(
            int c,
            int firstBase,
            int secondBase,
            int thirdBase,
            int ss,
            int lf,
            int cf,
            int rf,
            int p) {
        public static FieldDefense uniform(int dexMod) {
            return new FieldDefense(
                    dexMod, dexMod, dexMod, dexMod, dexMod, dexMod, dexMod, dexMod, dexMod);
        }

        int infielderForSpray(double sprayAngleDeg) {
            if (sprayAngleDeg < -22.5) return thirdBase;
            if (sprayAngleDeg < 0) return ss;
            if (sprayAngleDeg < 22.5) return secondBase;
            return firstBase;
        }

        int doublePlayDexMod() {
            return Math.floorDiv(ss + secondBase, 2);
        }
    }

    public record Situation(
            int batterEffectiveDex,
            int defenseAvgDexMod,
            int outs,
            boolean runnerOnFirst,
            boolean runnerOnThird,
            SpecialRule offensePlay,
            SpecialRule defensePlay,
            SignatureTrait stadiumTrait,
            FieldDefense defense) {
        public Situation(
                int batterEffectiveDex,
                int defenseAvgDexMod,
                int outs,
                boolean runnerOnFirst,
                boolean runnerOnThird,
                SpecialRule offensePlay,
                SpecialRule defensePlay,
                SignatureTrait stadiumTrait) {
            this(
                    batterEffectiveDex,
                    defenseAvgDexMod,
                    outs,
                    runnerOnFirst,
                    runnerOnThird,
                    offensePlay,
                    defensePlay,
                    stadiumTrait,
                    FieldDefense.uniform(defenseAvgDexMod));
        }
    }

    public Outcome resolve(BattedBallTelemetry ball, StadiumPayload stadium, Situation situation) {
        double wallDistance = stadium.getWallDistance(ball.sprayAngleDeg());
        double wallHeight = stadium.getWallHeight(ball.sprayAngleDeg());
        var nearest = nearestOutfielder(ball.landingXFt(), ball.landingYFt(), situation.defense());
        int batterDexMod = CardStatsCalculator.modifier(situation.batterEffectiveDex());
        if (ball.carryDistanceFt() >= wallDistance) {
            if (ball.heightAtWallFt() > wallHeight) {
                return Outcome.HOME_RUN;
            }
            if (situation.stadiumTrait() == SignatureTrait.WALL_CAROM
                    && ball.sprayAngleDeg() <= -15
                    && situation.batterEffectiveDex() < 14) {
                return Outcome.SINGLE;
            }
            return batterDexMod >= 3 && nearest.distance() >= 70 ? Outcome.TRIPLE : Outcome.DOUBLE;
        }
        if (ball.launchAngleDeg() < 10) {
            return resolveGrounder(
                    ball.exitVelocityMph(), ball.sprayAngleDeg(), stadium, situation, batterDexMod);
        }
        if (ball.launchAngleDeg() < 25) {
            double radius = Math.max(0, 35 + 3.0 * nearest.dexMod()) * stadium.outfieldRangeMod();
            return nearest.distance() <= radius ? Outcome.LINEOUT : gapHit(ball.carryDistanceFt());
        }
        if (ball.launchAngleDeg() < 55) {
            double radius = Math.max(0, 65 + 5.0 * nearest.dexMod()) * stadium.outfieldRangeMod();
            if (nearest.distance() <= radius) {
                return situation.runnerOnThird()
                                && situation.outs() < 2
                                && ball.carryDistanceFt() >= 230
                        ? Outcome.SACRIFICE_FLY
                        : Outcome.FLYOUT;
            }
            return ball.carryDistanceFt() >= 325 && batterDexMod >= 2
                    ? Outcome.TRIPLE
                    : gapHit(ball.carryDistanceFt());
        }
        return Outcome.POPOUT;
    }

    private Outcome resolveGrounder(
            double exitVelocity,
            double sprayAngleDeg,
            StadiumPayload stadium,
            Situation situation,
            int batterDexMod) {
        if (situation.offensePlay() == SpecialRule.BUNT) {
            return batterDexMod >= 3 && dice.rollD20() + batterDexMod >= 16
                    ? Outcome.SINGLE
                    : Outcome.SACRIFICE_BUNT;
        }
        int speedMod =
                Math.floorDiv(
                        (int) Math.floor(exitVelocity * stadium.groundballSpeedMod()) - 75, 10);
        int infieldIn = situation.defensePlay() == SpecialRule.INFIELD_IN ? 2 : 0;
        int fielderDexMod = situation.defense().infielderForSpray(sprayAngleDeg);
        if (dice.rollD20() + batterDexMod + speedMod > 13 + fielderDexMod + infieldIn) {
            return Outcome.SINGLE;
        }
        if (situation.runnerOnFirst()
                && situation.outs() < 2
                && exitVelocity >= 75
                && situation.offensePlay() != SpecialRule.HIT_AND_RUN
                && dice.rollD20() + situation.defense().doublePlayDexMod() >= 11 + batterDexMod) {
            return Outcome.DOUBLE_PLAY;
        }
        return Outcome.GROUNDOUT;
    }

    private static Outcome gapHit(double carry) {
        return carry >= 260 ? Outcome.DOUBLE : Outcome.SINGLE;
    }

    private record OutfieldTarget(double distance, int dexMod) {}

    private static OutfieldTarget nearestOutfielder(double x, double y, FieldDefense defense) {
        double lf = Math.hypot(x + CORNER_X, y - CORNER_Y);
        double cf = Math.hypot(x, y - 315);
        double rf = Math.hypot(x - CORNER_X, y - CORNER_Y);
        if (cf <= lf && cf <= rf) return new OutfieldTarget(cf, defense.cf());
        return lf <= rf
                ? new OutfieldTarget(lf, defense.lf())
                : new OutfieldTarget(rf, defense.rf());
    }
}
