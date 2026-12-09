package com.dugoutsanddragons.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.dugoutsanddragons.model.BatterPayload;
import com.dugoutsanddragons.model.EquipmentPayload;

import org.junit.jupiter.api.Test;

import java.util.List;

class CardStatsCalculatorTest {
    private final CardStatsCalculator calculator = new CardStatsCalculator();

    @Test
    void sumsEquipmentAndRoundsNegativeModifiersDown() {
        var batter =
                new BatterPayload(
                        9, 10, 11, 12, 13, 14, BatterPayload.Handedness.R, 25, 2, List.of());
        var bonus =
                new EquipmentPayload(
                        EquipmentPayload.SlotTarget.BATTER,
                        new EquipmentPayload.StatBonuses(0, 2, 0, 1, 0, 0),
                        0,
                        0,
                        0,
                        0,
                        0,
                        List.of());
        assertThat(calculator.effectiveStats(batter, List.of(bonus, bonus)))
                .isEqualTo(new CardStatsCalculator.Stats(9, 14, 11, 14, 13, 14));
        assertThat(CardStatsCalculator.modifier(9)).isEqualTo(-1);
        assertThat(CardStatsCalculator.modifier(11)).isZero();
    }

    @Test
    void fatigueAtThresholdHalfThresholdAndEmpty() {
        assertThat(calculator.fatigue(30, 100, 10))
                .isEqualTo(new CardStatsCalculator.Fatigue(0, 0));
        assertThat(calculator.fatigue(15, 100, 10))
                .isEqualTo(new CardStatsCalculator.Fatigue(2, 2.5));
        assertThat(calculator.fatigue(0, 100, 10)).isEqualTo(new CardStatsCalculator.Fatigue(4, 5));
    }
}
