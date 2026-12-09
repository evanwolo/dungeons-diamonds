package com.dugoutsanddragons.engine;

import static com.dugoutsanddragons.model.BatterPayload.Handedness.*;
import static com.dugoutsanddragons.model.EquipmentPayload.SlotTarget.*;
import static com.dugoutsanddragons.model.PitchPayload.PitchClass.*;
import static com.dugoutsanddragons.model.PitchPayload.PrimaryStat.*;

import com.dugoutsanddragons.model.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class CardGenerator {
    private static final Player[] BATTERS = {
        new Player("Power Hitter", 24, .35, 32, 14, 16, 10, 12, 16),
        new Player("Contact Hitter", 24.5, .35, 12, 30, 14, 20, 14, 10),
        new Player("Speedster", 26, .40, 10, 32, 20, 12, 14, 12),
        new Player("Patient Eye", 24.5, .30, 14, 16, 14, 22, 24, 10),
        new Player("Balanced Batter", 25, .35, 17, 17, 17, 17, 16, 16)
    };
    private static final Player[] PITCHERS = {
        new Player("Flamethrower", 65, 2, 32, 16, 20, 10, 10, 12),
        new Player("Command Artist", 65, 2, 12, 16, 14, 22, 26, 10),
        new Player("Breaking Specialist", 65, 2, 12, 30, 14, 16, 18, 10),
        new Player("Workhorse", 72, 2, 16, 14, 28, 12, 14, 16)
    };

    private record Player(String name, double base, double factor, int... weights) {}

    private enum Pitch {
        FOUR_SEAM(FASTBALL, STR, 91, 96, 2150, 2450, -6, 6, 12, 18, 4, 1, 1),
        SINKER(FASTBALL, STR, 90, 95, 1950, 2250, 10, 16, 4, 9, 4, 1, 1),
        CUTTER(FASTBALL, STR, 86, 91, 2250, 2550, -8, -3, 6, 11, 4, 2, 1),
        CURVEBALL(BREAKING, DEX, 75, 81, 2500, 2950, -10, -4, -16, -10, 5, 2, 0),
        SLIDER(BREAKING, DEX, 81, 87, 2400, 2800, -16, -8, -4, 2, 5, 2, 0),
        CHANGEUP(OFFSPEED, INT, 80, 86, 1500, 1850, 10, 15, 2, 7, 3, 1, 2),
        SPLITTER(OFFSPEED, INT, 82, 87, 1250, 1600, 2, 6, -12, -6, 5, 3, -1);

        final PitchPayload.PitchClass kind;
        final PitchPayload.PrimaryStat stat;
        final int[] parameters;

        Pitch(PitchPayload.PitchClass kind, PitchPayload.PrimaryStat stat, int... parameters) {
            this.kind = kind;
            this.stat = stat;
            this.parameters = parameters;
        }
    }

    private enum Gear {
        BAT,
        BATTING_GLOVES,
        CLEATS,
        EYE_BLACK,
        PINE_TAR,
        PITCHING_GRIP
    }

    private enum Park {
        BALANCED_PARK,
        LAUNCHPAD,
        PITCHERS_PARK,
        ASYMMETRIC_WALL,
        TURF_DOME
    }

    private record Generated(String name, Card.Payload payload) {}

    public Card generate(CardType type, CardRarity rarity, long seed) {
        if (rarity == CardRarity.LEGENDARY) {
            throw new IllegalArgumentException("Legendary cards are curated.");
        }
        int tier = rarity.ordinal();
        DiceRoller dice = new SeededDiceRoller(seed);
        Generated generated =
                switch (type) {
                    case BATTER -> player(dice, tier, false);
                    case PITCHER -> player(dice, tier, true);
                    case PITCH -> pitch(dice, tier);
                    case EQUIPMENT -> equipment(dice, tier);
                    case PLAY -> play(dice, tier);
                    case STADIUM -> stadium(dice);
                };
        return new Card(
                null,
                type,
                rarity,
                CardOrigin.PROCEDURAL,
                null,
                seed,
                generated.name(),
                tier + 1,
                null,
                generated.payload());
    }

    private Generated player(DiceRoller dice, int tier, boolean pitcher) {
        Player template = pick(dice, pitcher ? PITCHERS : BATTERS);
        int[] stats = {8, 8, 8, 8, 8, 8};
        int budget = 66 + 5 * tier + dice.nextInt(5) - 2;
        for (int point = 48; point < budget; point++) {
            int totalWeight = 0;
            for (int i = 0; i < stats.length; i++) {
                if (stats[i] < 18) totalWeight += template.weights()[i];
            }
            int draw = dice.nextInt(totalWeight);
            for (int i = 0; i < stats.length; i++) {
                if (stats[i] < 18 && (draw -= template.weights()[i]) < 0) {
                    stats[i]++;
                    break;
                }
            }
        }
        var hand =
                pick(
                        dice,
                        pitcher
                                ? new BatterPayload.Handedness[] {L, R}
                                : BatterPayload.Handedness.values());
        if (pitcher) {
            var affixes = affixes(dice, tier, CardAffix.HIGH_STAMINA, CardAffix.RUNNER_PRESSURE);
            int stamina = (int) (template.base() + template.factor() * (stats[2] - 8) + tier * 3);
            return new Generated(
                    template.name(),
                    new PitcherPayload(
                            stats[0],
                            stats[1],
                            stats[2],
                            stats[3],
                            stats[4],
                            stats[5],
                            hand,
                            Math.clamp(stamina, 65, 100),
                            4,
                            2,
                            affixes));
        }
        var affixes =
                affixes(
                        dice,
                        tier,
                        CardAffix.CLUTCH_TWO_OUTS,
                        CardAffix.FASTBALL_HUNTER,
                        CardAffix.GAP_POWER);
        double speed = Math.clamp(template.base() + template.factor() * (stats[1] - 8), 24, 30);
        return new Generated(
                template.name(),
                new BatterPayload(
                        stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], hand, speed, 2,
                        affixes));
    }

    private Generated pitch(DiceRoller dice, int tier) {
        Pitch template = pick(dice, Pitch.values());
        int[] p = template.parameters;
        double velo = Math.clamp(range(dice, p[0], p[1]) + .8 * tier, 72, 99);
        int spin = Math.clamp(p[2] + dice.nextInt(p[3] - p[2] + 1) + 60 * tier, 1200, 3100);
        double horizontal = range(dice, p[4], p[5]);
        double vertical = range(dice, p[6], p[7]);
        var affixes =
                affixes(
                        dice,
                        tier,
                        CardAffix.HEAVY_RIDE,
                        CardAffix.LATE_BITE,
                        CardAffix.EFFICIENT_GRIP);
        return new Generated(
                displayName(template),
                new PitchPayload(
                        template.kind,
                        velo,
                        spin,
                        horizontal,
                        vertical,
                        p[8],
                        template.stat,
                        p[9] + (tier >= 2 ? 1 : 0),
                        p[10],
                        affixes));
    }

    private Generated equipment(DiceRoller dice, int tier) {
        Gear gear = pick(dice, Gear.values());
        int magnitude = Math.max(1, tier);
        var target =
                switch (gear) {
                    case PINE_TAR, PITCHING_GRIP -> PITCHER;
                    case EYE_BLACK -> ANY;
                    default -> BATTER;
                };
        boolean wisdom = gear == Gear.EYE_BLACK && dice.nextInt(2) == 0;
        var stats =
                switch (gear) {
                    case BAT -> new EquipmentPayload.StatBonuses(magnitude, 0, 0, 0, 0, 0);
                    case BATTING_GLOVES, PINE_TAR ->
                            new EquipmentPayload.StatBonuses(0, magnitude, 0, 0, 0, 0);
                    case CLEATS ->
                            new EquipmentPayload.StatBonuses(
                                    0, (magnitude + 1) / 2, Math.max(1, magnitude / 2), 0, 0, 0);
                    case EYE_BLACK ->
                            new EquipmentPayload.StatBonuses(
                                    0, 0, 0, wisdom ? 0 : magnitude, wisdom ? magnitude : 0, 0);
                    case PITCHING_GRIP ->
                            new EquipmentPayload.StatBonuses(0, 0, 0, 0, magnitude, 0);
                };
        var affixes =
                target == PITCHER
                        ? affixes(dice, tier, CardAffix.HEAVY_RIDE, CardAffix.EFFICIENT_GRIP)
                        : affixes(dice, tier, CardAffix.BARREL_SWEET_SPOT, CardAffix.STEAL_BURST);
        double ev = gear == Gear.BAT ? 0.5 + 0.75 * tier : 0;
        int spin = gear == Gear.PINE_TAR ? 60 + 50 * tier : 0;
        int contact =
                switch (gear) {
                    case BATTING_GLOVES -> 1 + tier / 2;
                    case EYE_BLACK -> tier >= 2 ? 1 : 0;
                    default -> 0;
                };
        int command = gear == Gear.PITCHING_GRIP ? 1 + tier / 2 : 0;
        int stamina = gear == Gear.PITCHING_GRIP && tier >= 2 ? -1 : 0;
        return new Generated(
                displayName(gear),
                new EquipmentPayload(target, stats, ev, spin, contact, command, stamina, affixes));
    }

    private Generated play(DiceRoller dice, int tier) {
        var rule = pick(dice, PlayPayload.SpecialRule.values());
        var side =
                switch (rule) {
                    case INFIELD_IN, PITCHOUT, MOUND_VISIT -> PlayPayload.Side.DEFENSE;
                    default -> PlayPayload.Side.OFFENSE;
                };
        int contact =
                switch (rule) {
                    case HIT_AND_RUN -> 1 + tier / 2;
                    case BUNT -> 3;
                    default -> 0;
                };
        double launch =
                switch (rule) {
                    case STEAL -> 13;
                    case HIT_AND_RUN -> 8;
                    case BUNT -> -8;
                    default -> 0;
                };
        int command =
                switch (rule) {
                    case PITCHOUT -> 2;
                    case MOUND_VISIT -> 1;
                    default -> 0;
                };
        return new Generated(
                displayName(rule),
                new PlayPayload(
                        side,
                        PlayPayload.Tier.TACTICAL,
                        rule.name(),
                        contact,
                        rule == PlayPayload.SpecialRule.BUNT ? -3 : 0,
                        launch,
                        command,
                        rule == PlayPayload.SpecialRule.PITCHOUT ? -2 : 0,
                        rule));
    }

    private Generated stadium(DiceRoller dice) {
        Park park = pick(dice, Park.values());
        var grass = StadiumPayload.SurfaceType.NATURAL_GRASS;
        StadiumPayload payload =
                switch (park) {
                    case BALANCED_PARK ->
                            symmetrical(
                                    dice,
                                    new int[] {325, 335, 370, 380, 400, 410, 9, 12},
                                    .98,
                                    1.02,
                                    0,
                                    5,
                                    0,
                                    359,
                                    "ironworks",
                                    false);
                    case LAUNCHPAD ->
                            symmetrical(
                                    dice,
                                    new int[] {310, 325, 360, 375, 390, 405, 6, 10},
                                    .82,
                                    .90,
                                    4,
                                    10,
                                    330,
                                    390,
                                    "cloudspire",
                                    false);
                    case PITCHERS_PARK ->
                            symmetrical(
                                    dice,
                                    new int[] {335, 350, 385, 400, 410, 425, 12, 18},
                                    1.04,
                                    1.10,
                                    5,
                                    12,
                                    150,
                                    210,
                                    "harbor",
                                    false);
                    case TURF_DOME ->
                            symmetrical(
                                    dice,
                                    new int[] {325, 335, 365, 380, 395, 405, 10, 12},
                                    1,
                                    1,
                                    0,
                                    0,
                                    0,
                                    0,
                                    "clockwork",
                                    true);
                    case ASYMMETRIC_WALL -> {
                        double left = range(dice, 305, 320);
                        double center = range(dice, 390, 405);
                        double right = range(dice, 305, 325);
                        yield new StadiumPayload(
                                left,
                                (left + center) / 2,
                                center,
                                (center + right) / 2,
                                right,
                                range(dice, 24, 34),
                                range(dice, 10, 14),
                                range(dice, 5, 10),
                                range(dice, .98, 1.04),
                                0,
                                0,
                                grass,
                                1,
                                1,
                                0,
                                0,
                                "bastion");
                    }
                };
        return new Generated(displayName(park), payload);
    }

    private StadiumPayload symmetrical(
            DiceRoller dice,
            int[] bounds,
            double minDensity,
            double maxDensity,
            int minWind,
            int maxWind,
            int minDir,
            int maxDir,
            String theme,
            boolean turf) {
        return new StadiumPayload(
                range(dice, bounds[0], bounds[1]),
                range(dice, bounds[2], bounds[3]),
                range(dice, bounds[4], bounds[5]),
                range(dice, bounds[2], bounds[3]),
                range(dice, bounds[0], bounds[1]),
                range(dice, bounds[6], bounds[7]),
                range(dice, bounds[6], bounds[7]),
                range(dice, bounds[6], bounds[7]),
                range(dice, minDensity, maxDensity),
                range(dice, minWind, maxWind),
                maxDir == minDir ? minDir : (minDir + dice.nextInt(maxDir - minDir + 1)) % 360,
                turf
                        ? StadiumPayload.SurfaceType.FAST_TURF
                        : StadiumPayload.SurfaceType.NATURAL_GRASS,
                turf ? range(dice, 1.08, 1.14) : 1,
                turf ? range(dice, 1.02, 1.06) : 1,
                turf ? 1 : 0,
                0,
                theme);
    }

    private List<CardAffix> affixes(DiceRoller dice, int tier, CardAffix... eligible) {
        int count =
                switch (tier) {
                    case 1 -> dice.nextDouble() < .5 ? 1 : 0;
                    case 2 -> 1;
                    case 3 -> 2;
                    default -> 0;
                };
        var pool = new ArrayList<>(List.of(eligible));
        var selected = new ArrayList<CardAffix>(count);
        for (int i = 0; i < count; i++) selected.add(pool.remove(dice.nextInt(pool.size())));
        return selected;
    }

    private static <T> T pick(DiceRoller dice, T[] values) {
        return values[dice.nextInt(values.length)];
    }

    private static double range(DiceRoller dice, double min, double max) {
        return min == max ? min : min + (max - min) * dice.nextDouble();
    }

    private static String displayName(Enum<?> archetype) {
        return String.join(
                " ",
                java.util.Arrays.stream(archetype.name().toLowerCase(Locale.ROOT).split("_"))
                        .map(word -> Character.toUpperCase(word.charAt(0)) + word.substring(1))
                        .toList());
    }
}
