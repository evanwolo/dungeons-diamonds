package com.dugoutsanddragons.engine;

import static com.dugoutsanddragons.engine.CardStatsCalculator.modifier;
import static com.dugoutsanddragons.model.CardAffix.*;
import static com.dugoutsanddragons.model.PitchPayload.PitchClass.*;
import static com.dugoutsanddragons.model.SignatureTrait.*;

import com.dugoutsanddragons.model.*;
import com.dugoutsanddragons.model.PendingPitch.Zone;
import com.dugoutsanddragons.model.PlayPayload.SpecialRule;

import java.util.List;

public final class MatchupResolver {
    private static final int[][] SHADOW = {
        {1, 1}, {1, 2}, {1, 3}, {2, 1}, {2, 3}, {3, 1}, {3, 2}, {3, 3}
    };
    private static final int[][] CHASE = {
        {0, 1}, {0, 2}, {0, 3}, {1, 0}, {1, 4}, {2, 0}, {2, 4}, {3, 0}, {3, 4}, {4, 1}, {4, 2},
        {4, 3}
    };
    private static final int[][] CORNERS = {{0, 0}, {0, 4}, {4, 0}, {4, 4}};

    private final DiceRoller dice;
    private final CardStatsCalculator stats = new CardStatsCalculator();

    public MatchupResolver(DiceRoller dice) {
        this.dice = dice;
    }

    public record Player(Card card, List<Card> equipment) {
        public Player {
            equipment = List.copyOf(equipment);
        }

        List<EquipmentPayload> gear() {
            return equipment.stream().map(item -> (EquipmentPayload) item.payload()).toList();
        }

        CardStatsCalculator.Stats effectiveStats(CardStatsCalculator calculator) {
            return card.payload() instanceof BatterPayload batter
                    ? calculator.effectiveStats(batter, gear())
                    : calculator.effectiveStats((PitcherPayload) card.payload(), gear());
        }

        boolean hasAffix(CardAffix affix) {
            return card.payload() instanceof BatterPayload batter
                    ? batter.affixes().contains(affix)
                    : ((PitcherPayload) card.payload()).affixes().contains(affix);
        }

        BatterPayload.Handedness handedness() {
            return card.payload() instanceof BatterPayload batter
                    ? batter.handedness()
                    : ((PitcherPayload) card.payload()).handedness();
        }

        boolean gearHasAffix(CardAffix affix) {
            return gear().stream().anyMatch(item -> item.affixes().contains(affix));
        }

        boolean gearHasTrait(SignatureTrait trait) {
            return equipment.stream().anyMatch(item -> item.traitCode() == trait);
        }

        public int maxStamina() {
            var pitcher = (PitcherPayload) card.payload();
            return Math.min(
                    100,
                    pitcher.maxStamina() + (pitcher.affixes().contains(HIGH_STAMINA) ? 10 : 0));
        }
    }

    public record PitchResult(PendingPitch pitch, int remainingStamina) {}

    public enum PlateResult {
        BALL,
        CALLED_STRIKE,
        SWINGING_STRIKE,
        FOUL,
        FOUL_TIP,
        CONTACT
    }

    public record SwingResult(
            PlateResult result,
            Integer stuffDie,
            Integer stuffScore,
            Integer swingDie,
            Integer swingScore,
            Integer batterTakeDie,
            Integer pitcherTakeDie,
            boolean calledShot,
            BattedBallPhysics.Contact contact) {}

    public record SwingContext(
            int outs,
            int strikes,
            boolean scoringPosition,
            boolean homeBatting,
            Long lastPitchId,
            PitchPayload.PitchClass lastPitchClass,
            boolean calledShotUsed,
            PitchPrediction predictedPitch,
            Integer targetRow,
            Integer targetCol) {
        public SwingContext(
                int outs,
                int strikes,
                boolean scoringPosition,
                boolean homeBatting,
                Long lastPitchId,
                PitchPayload.PitchClass lastPitchClass,
                boolean calledShotUsed) {
            this(
                    outs,
                    strikes,
                    scoringPosition,
                    homeBatting,
                    lastPitchId,
                    lastPitchClass,
                    calledShotUsed,
                    null,
                    null,
                    null);
        }
    }

    private record Location(Zone zone, int stuffMod) {}

    public PitchResult resolvePitch(
            Player pitcher, Card pitchCard, Card playCard, StadiumPayload stadium, int stamina) {
        return resolvePitch(pitcher, pitchCard, playCard, stadium, stamina, null, null);
    }

    public PitchResult resolvePitch(
            Player pitcher,
            Card pitchCard,
            Card playCard,
            StadiumPayload stadium,
            int stamina,
            Integer targetRow,
            Integer targetCol) {
        var grip = (PitchPayload) pitchCard.payload();
        var play = (PlayPayload) playCard.payload();
        var effective = pitcher.effectiveStats(stats);
        int maxStamina = pitcher.maxStamina();
        int available =
                play.specialRule() == SpecialRule.MOUND_VISIT
                        ? Math.min(maxStamina, stamina + 15)
                        : stamina;
        var fatigue = stats.fatigue(available, maxStamina, effective.con());
        var equipment = pitcher.gear();
        int spinBonus = equipment.stream().mapToInt(EquipmentPayload::spinBonusRpm).sum();
        if (grip.affixes().contains(HEAVY_RIDE)) spinBonus += 150;
        spinBonus +=
                150
                        * equipment.stream()
                                .filter(item -> item.affixes().contains(HEAVY_RIDE))
                                .count();
        int commandBonus = equipment.stream().mapToInt(EquipmentPayload::commandBonus).sum();
        int cost =
                grip.staminaCost()
                        - (grip.affixes().contains(EFFICIENT_GRIP) ? 1 : 0)
                        + equipment.stream().mapToInt(EquipmentPayload::staminaCostDelta).sum()
                        - (int)
                                equipment.stream()
                                        .filter(item -> item.affixes().contains(EFFICIENT_GRIP))
                                        .count();
        double velocity =
                grip.baseVeloMph()
                        + 1.5 * modifier(effective.str())
                        - fatigue.velocityDropMph()
                        + dice.nextDouble() * 3
                        - 1.5;
        int spin =
                (int)
                        Math.round(
                                grip.baseSpinRpm()
                                        + 80 * modifier(effective.dex())
                                        + spinBonus
                                        + dice.nextDouble() * 150
                                        - 75);
        double effectiveBreak =
                Math.hypot(grip.hBreakIn(), grip.vBreakIn()) * stadium.airDensityFactor();
        int raw = dice.rollD20();
        int command =
                raw
                        + modifier(effective.wis())
                        + grip.commandMod()
                        + play.commandMod()
                        + commandBonus
                        - fatigue.penalty();
        Location location =
                locate(
                        raw,
                        command,
                        play.playCode(),
                        pitcher.card().traitCode() == PAINT_THE_BLACK);
        boolean hasShadowTarget =
                targetRow != null
                        && targetCol != null
                        && targetRow >= 1
                        && targetRow <= 3
                        && targetCol >= 1
                        && targetCol <= 3
                        && !(targetRow == 2 && targetCol == 2);
        int[] cell =
                switch (location.zone()) {
                    case HEART -> new int[] {2, 2};
                    case DOTTED, SHADOW ->
                            hasShadowTarget
                                    ? new int[] {targetRow, targetCol}
                                    : SHADOW[dice.nextInt(SHADOW.length)];
                    case CHASE -> CHASE[dice.nextInt(CHASE.length)];
                    case BALL, WILD_PITCH -> CORNERS[dice.nextInt(CORNERS.length)];
                };
        return new PitchResult(
                new PendingPitch(
                        pitchCard.id(),
                        playCard.id(),
                        grip.pitchClass(),
                        velocity,
                        spin,
                        effectiveBreak,
                        location.zone(),
                        cell[0],
                        cell[1],
                        raw,
                        command,
                        location.stuffMod(),
                        fatigue.penalty()),
                Math.max(0, available - Math.max(1, cost)));
    }

    private Location locate(int raw, int command, String playCode, boolean paintTrait) {
        if (raw == 1) return new Location(Zone.WILD_PITCH, 0);
        if (raw == 20 || command >= 18) return new Location(Zone.DOTTED, 3);
        boolean paint = "PAINT_CORNERS".equals(playCode);
        boolean chase = "CHASE_PITCH".equals(playCode);
        if (command >= 12) {
            if (chase) return new Location(Zone.CHASE, 1);
            if (paint || dice.nextInt(2) == 1) return new Location(Zone.SHADOW, 1);
            return new Location(Zone.HEART, 0);
        }
        if (command >= 6) {
            if (paint && paintTrait) return new Location(Zone.SHADOW, 0);
            if (chase || (paint && dice.nextInt(2) == 0)) return new Location(Zone.CHASE, 0);
            return new Location(Zone.HEART, -2);
        }
        if (paint || chase) return new Location(Zone.BALL, 0);
        return new Location(Zone.HEART, -4);
    }

    public String scoutingHint(Player batter, PitchPayload pitch, StadiumPayload stadium) {
        var effective = batter.effectiveStats(stats);
        int perception =
                10
                        + modifier(effective.intStat())
                        + modifier(effective.wis())
                        + stadium.pitchRecognitionMod();
        if (perception < 12 + pitch.stuffMod()) return null;
        return switch (pitch.pitchClass()) {
            case FASTBALL -> "High velocity read";
            case BREAKING -> "Sharp breaking spin";
            case OFFSPEED -> "Offspeed deceleration";
        };
    }

    public SwingResult resolveSwing(
            Player batter,
            Player pitcher,
            Card pitchCard,
            PlayPayload offense,
            PlayPayload defense,
            PendingPitch pitch,
            StadiumPayload stadium,
            SwingContext context) {
        var batting = batter.effectiveStats(stats);
        var pitching = pitcher.effectiveStats(stats);
        if (pitch.zone() == Zone.WILD_PITCH
                || "TAKE_PITCH".equals(offense.playCode())
                || offense.specialRule() == SpecialRule.STEAL) {
            return takePitch(pitch, modifier(batting.wis()), modifier(pitching.wis()));
        }

        var grip = (PitchPayload) pitchCard.payload();
        var thrower = (PitcherPayload) pitcher.card().payload();
        int stuffDie = dice.rollD20();
        int swingDie = dice.rollD20();
        int primary =
                switch (grip.primaryStat()) {
                    case STR -> pitching.str();
                    case DEX -> pitching.dex();
                    case INT -> pitching.intStat();
                };
        int stuff =
                stuffDie
                        + modifier(primary)
                        + grip.stuffMod()
                        + defense.stuffMod()
                        + pitch.zoneStuffMod()
                        - pitch.fatiguePenalty();
        if (grip.pitchClass() == BREAKING) {
            if (stadium.airDensityFactor() >= 1.05) stuff++;
            if (stadium.airDensityFactor() <= .88) stuff--;
        }
        if (context.lastPitchClass() != null && context.lastPitchClass() != grip.pitchClass()) {
            stuff += Math.max(0, modifier(pitching.intStat()));
        }
        if (context.scoringPosition()) {
            stuff +=
                    modifier(pitching.cha())
                            + (context.homeBatting() ? 0 : stadium.homeCrowdChaMod())
                            + (thrower.affixes().contains(RUNNER_PRESSURE) ? 1 : 0);
        }
        if ((pitch.zone() == Zone.SHADOW || pitch.zone() == Zone.DOTTED)
                && pitcher.card().traitCode() == PAINT_THE_BLACK) stuff += 2;
        if (pitch.zone() == Zone.HEART && batter.gearHasTrait(CRUSH_MISTAKES)) stuff -= 2;
        if (context.strikes() == 2 && grip.affixes().contains(LATE_BITE)) stuff++;

        boolean bottomFallsOut = pitchCard.traitCode() == BOTTOM_FALLS_OUT;
        int chase =
                switch (pitch.zone()) {
                    case HEART, SHADOW, DOTTED -> 0;
                    case CHASE -> bottomFallsOut ? 8 : 4;
                    case BALL, WILD_PITCH -> 8;
                };
        int gearContact = batter.gear().stream().mapToInt(EquipmentPayload::contactBonus).sum();
        int swing = swingDie + modifier(batting.dex()) + offense.contactMod() + gearContact - chase;
        if (context.lastPitchId() != null && context.lastPitchId() == pitch.pitchCardId()) {
            swing += Math.max(1, modifier(batting.intStat()));
        }
        if (context.strikes() == 2) swing += Math.max(0, modifier(batting.con()));
        if (context.outs() == 2 || context.scoringPosition()) {
            swing +=
                    modifier(batting.cha())
                            + (context.homeBatting() ? stadium.homeCrowdChaMod() : 0);
        }
        if (context.outs() == 2 && batter.hasAffix(CLUTCH_TWO_OUTS)) swing++;
        if (grip.pitchClass() == FASTBALL && batter.hasAffix(FASTBALL_HUNTER)) swing++;

        double evBonus = 0;
        if (context.predictedPitch() != null) {
            boolean predictedFastball = context.predictedPitch() == PitchPrediction.FASTBALL;
            boolean actualFastball = grip.pitchClass() == FASTBALL;
            if (predictedFastball == actualFastball) {
                swing += 3;
                evBonus += 2.0;
            } else {
                swing -= 2;
            }
        }
        if (context.targetRow() != null && context.targetCol() != null) {
            if (pitch.row() == context.targetRow() && pitch.column() == context.targetCol()) {
                swing += 3;
                evBonus += 2.0;
            } else {
                swing -= 1;
            }
        }
        boolean calledShot =
                !context.calledShotUsed()
                        && batter.card().traitCode() == CALLED_SHOT
                        && "POWER_SWING".equals(offense.playCode())
                        && pitch.zone() == Zone.HEART;
        if (calledShot) {
            swing += 3;
            evBonus += 5;
        }

        int margin = swing - stuff;
        if (swingDie == 20) margin = Math.max(margin, 8);
        PlateResult result = contactResult(swingDie, margin, context.strikes());
        BattedBallPhysics.Contact contact = null;
        if (result == PlateResult.CONTACT) {
            double equipmentEv =
                    batter.gear().stream().mapToDouble(EquipmentPayload::evBonusMph).sum();
            contact =
                    new BattedBallPhysics.Contact(
                            pitch.velocityMph(),
                            pitch.spinRpm(),
                            pitch.row(),
                            grip.vBreakIn(),
                            bottomFallsOut,
                            modifier(batting.str()),
                            batter.handedness(),
                            margin,
                            offense,
                            equipmentEv,
                            evBonus,
                            batter.gearHasAffix(BARREL_SWEET_SPOT),
                            batter.hasAffix(GAP_POWER));
        }
        return new SwingResult(
                result, stuffDie, stuff, swingDie, swing, null, null, calledShot, contact);
    }

    private PlateResult contactResult(int swingDie, int margin, int strikes) {
        if (swingDie == 1 || margin <= -4) return PlateResult.SWINGING_STRIKE;
        if (strikes == 2 && margin == -3) return PlateResult.FOUL_TIP;
        return margin < 0 ? PlateResult.FOUL : PlateResult.CONTACT;
    }

    private SwingResult takePitch(PendingPitch pitch, int batterWis, int pitcherWis) {
        Integer batterRoll = null;
        Integer pitcherRoll = null;
        PlateResult result = PlateResult.BALL;
        switch (pitch.zone()) {
            case HEART -> result = PlateResult.CALLED_STRIKE;
            case SHADOW, DOTTED -> {
                batterRoll = dice.rollD20();
                pitcherRoll = dice.rollD20();
                int defense = pitcherRoll + pitcherWis + (pitch.zone() == Zone.DOTTED ? 2 : 0);
                if (defense >= batterRoll + batterWis) result = PlateResult.CALLED_STRIKE;
            }
            default -> {}
        }
        return new SwingResult(
                result, null, null, null, null, batterRoll, pitcherRoll, false, null);
    }
}
