package com.dugoutsanddragons.engine;

import com.dugoutsanddragons.model.BatterPayload;
import com.dugoutsanddragons.model.EquipmentPayload;
import com.dugoutsanddragons.model.PitcherPayload;

import java.util.List;

public final class CardStatsCalculator {
    public record Stats(int str, int dex, int con, int intStat, int wis, int cha) {}

    public record Fatigue(int penalty, double velocityDropMph) {}

    public Stats effectiveStats(BatterPayload batter, List<EquipmentPayload> equipment) {
        return addBonuses(
                new Stats(
                        batter.str(),
                        batter.dex(),
                        batter.con(),
                        batter.intStat(),
                        batter.wis(),
                        batter.cha()),
                equipment);
    }

    public Stats effectiveStats(PitcherPayload pitcher, List<EquipmentPayload> equipment) {
        return addBonuses(
                new Stats(
                        pitcher.str(),
                        pitcher.dex(),
                        pitcher.con(),
                        pitcher.intStat(),
                        pitcher.wis(),
                        pitcher.cha()),
                equipment);
    }

    public static int modifier(int effectiveStat) {
        return Math.floorDiv(effectiveStat - 10, 2);
    }

    public Fatigue fatigue(int currentStamina, int maxStamina, int effectiveCon) {
        double threshold = Math.clamp(30 - 2 * modifier(effectiveCon), 15, 40);
        double staminaPercent = currentStamina * 100.0 / maxStamina;
        double ratio = Math.clamp((threshold - staminaPercent) / threshold, 0, 1);
        return new Fatigue((int) Math.ceil(ratio * 4), ratio * 5);
    }

    private Stats addBonuses(Stats base, List<EquipmentPayload> equipment) {
        int str = base.str(), dex = base.dex(), con = base.con();
        int intStat = base.intStat(), wis = base.wis(), cha = base.cha();
        for (EquipmentPayload item : equipment) {
            var bonus = item.statBonuses();
            str += bonus.str();
            dex += bonus.dex();
            con += bonus.con();
            intStat += bonus.intStat();
            wis += bonus.wis();
            cha += bonus.cha();
        }
        return new Stats(str, dex, con, intStat, wis, cha);
    }
}
