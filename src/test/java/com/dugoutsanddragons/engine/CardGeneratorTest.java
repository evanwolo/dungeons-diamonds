package com.dugoutsanddragons.engine;

import static org.assertj.core.api.Assertions.*;

import com.dugoutsanddragons.model.*;

import org.junit.jupiter.api.Test;

import java.util.List;

class CardGeneratorTest {
    private final CardGenerator generator = new CardGenerator();

    @Test
    void repeatsSeedAndHonorsBudgetsForEveryCardType() {
        for (CardType type : CardType.values()) {
            for (CardRarity rarity :
                    List.of(
                            CardRarity.COMMON,
                            CardRarity.UNCOMMON,
                            CardRarity.RARE,
                            CardRarity.EPIC)) {
                int tier = rarity.ordinal();
                for (long seed = 0; seed < 60; seed++) {
                    var card = generator.generate(type, rarity, seed);
                    assertThat(card).isEqualTo(generator.generate(type, rarity, seed));
                    assertThat(card.loadoutCost()).isEqualTo(tier + 1);
                    assertThat(card.origin()).isEqualTo(CardOrigin.PROCEDURAL);
                    if (card.payload() instanceof BatterPayload b) {
                        budget(tier, b.str(), b.dex(), b.con(), b.intStat(), b.wis(), b.cha());
                        affixes(tier, b.affixes());
                    } else if (card.payload() instanceof PitcherPayload p) {
                        budget(tier, p.str(), p.dex(), p.con(), p.intStat(), p.wis(), p.cha());
                        affixes(tier, p.affixes());
                        assertThat(p.maxStamina()).isBetween(65, 100);
                    } else if (card.payload() instanceof PitchPayload p) {
                        assertThat(p.baseVeloMph()).isBetween(72.0, 99.0);
                        assertThat(p.baseSpinRpm()).isBetween(1200, 3100);
                        affixes(tier, p.affixes());
                    } else if (card.payload() instanceof EquipmentPayload e) {
                        affixes(tier, e.affixes());
                    }
                }
            }
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> generator.generate(type, CardRarity.LEGENDARY, 0));
        }
    }

    @Test
    void seededRollerUsesLegacySequence() {
        var actual = new SeededDiceRoller(754L);
        var expected = new java.util.Random(754L);
        assertThat(actual.nextInt(17)).isEqualTo(expected.nextInt(17));
        assertThat(actual.nextDouble()).isEqualTo(expected.nextDouble());
        assertThat(actual.nextGaussian()).isEqualTo(expected.nextGaussian());
    }

    private void budget(int tier, int... stats) {
        assertThat(java.util.Arrays.stream(stats).allMatch(stat -> stat >= 8 && stat <= 18))
                .isTrue();
        assertThat(java.util.Arrays.stream(stats).sum()).isBetween(64 + 5 * tier, 68 + 5 * tier);
    }

    private void affixes(int tier, List<CardAffix> affixes) {
        assertThat(affixes)
                .doesNotHaveDuplicates()
                .hasSizeBetween(Math.max(0, tier - 1), tier == 0 ? 0 : Math.max(1, tier - 1));
    }
}
