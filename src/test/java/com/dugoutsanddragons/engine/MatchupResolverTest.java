package com.dugoutsanddragons.engine;

import static org.assertj.core.api.Assertions.*;

import com.dugoutsanddragons.model.*;

import org.junit.jupiter.api.Test;

import java.util.List;

class MatchupResolverTest {
    @Test
    void naturalOneWinsOverHighModifiedCommandAndUsesCorner() {
        var dice = new FixedDiceRoller().uniforms(.5, .5).integers(0, 3);
        var fixture = GameEngineTest.fixture();
        var result =
                new MatchupResolver(dice)
                        .resolvePitch(
                                fixture.home().pitcher(),
                                fixture.home().arsenal().getFirst(),
                                fixture.basicPlays().getFirst(),
                                (StadiumPayload) fixture.stadium().payload(),
                                100);
        assertThat(result.pitch().zone()).isEqualTo(PendingPitch.Zone.WILD_PITCH);
        assertThat(result.pitch().row()).isEqualTo(4);
        assertThat(result.pitch().column()).isEqualTo(4);
        assertThat(result.remainingStamina()).isEqualTo(96);
    }

    @Test
    void naturalTwentyGuaranteesContactAgainstHighStuff() {
        var fixture = GameEngineTest.fixture();
        var stadium = (StadiumPayload) fixture.stadium().payload();
        var take = (PlayPayload) fixture.basicPlays().get(1).payload();
        var attack = (PlayPayload) fixture.basicPlays().getFirst().payload();
        var pitcher = fixture.home().pitcher();
        var pitch = fixture.home().arsenal().getFirst();
        var batter = fixture.away().lineup().getFirst();
        var pending =
                new PendingPitch(
                        pitch.id(),
                        30,
                        PitchPayload.PitchClass.FASTBALL,
                        95,
                        2300,
                        10,
                        PendingPitch.Zone.BALL,
                        0,
                        0,
                        5,
                        3,
                        12,
                        0);
        var offense =
                new PlayPayload(take.side(), take.tier(), "CONTACT_SWING", 0, 0, 13, 0, 0, null);
        var result =
                new MatchupResolver(new FixedDiceRoller().integers(19, 19))
                        .resolveSwing(
                                batter,
                                pitcher,
                                pitch,
                                offense,
                                attack,
                                pending,
                                stadium,
                                new MatchupResolver.SwingContext(
                                        0, 0, false, false, null, null, false));
        assertThat(result.result()).isEqualTo(MatchupResolver.PlateResult.CONTACT);
        assertThat(result.contact().margin()).isEqualTo(8);
    }

    @Test
    void resolvePitchPlacesDottedOutcomeOnRequestedShadowCell() {
        var dice = new FixedDiceRoller().uniforms(.5, .5).integers(19);
        var fixture = GameEngineTest.fixture();
        var result =
                new MatchupResolver(dice)
                        .resolvePitch(
                                fixture.home().pitcher(),
                                fixture.home().arsenal().getFirst(),
                                fixture.basicPlays().getFirst(),
                                (StadiumPayload) fixture.stadium().payload(),
                                100,
                                1,
                                3);
        assertThat(result.pitch().zone()).isEqualTo(PendingPitch.Zone.DOTTED);
        assertThat(result.pitch().row()).isEqualTo(1);
        assertThat(result.pitch().column()).isEqualTo(3);
    }

    @Test
    void pitchAndZonePredictionsAdjustSwingScoreAndEvBonus() {
        var fixture = GameEngineTest.fixture();
        var stadium = (StadiumPayload) fixture.stadium().payload();
        var attack = (PlayPayload) fixture.basicPlays().getFirst().payload();
        var swing =
                new PlayPayload(
                        PlayPayload.Side.OFFENSE,
                        PlayPayload.Tier.BASIC,
                        "CONTACT_SWING",
                        0,
                        0,
                        13,
                        0,
                        0,
                        null);
        var pitcher = fixture.home().pitcher();
        var batter = fixture.away().lineup().getFirst();
        var fastball = fixture.home().arsenal().getFirst();
        var slider =
                new Card(
                        22L,
                        CardType.PITCH,
                        CardRarity.COMMON,
                        CardOrigin.CURATED,
                        null,
                        null,
                        "Slider",
                        1,
                        null,
                        new PitchPayload(
                                PitchPayload.PitchClass.BREAKING,
                                85,
                                2500,
                                -10,
                                -2,
                                5,
                                PitchPayload.PrimaryStat.DEX,
                                2,
                                0,
                                List.of()));
        var heartPitch =
                new PendingPitch(
                        fastball.id(),
                        30,
                        PitchPayload.PitchClass.FASTBALL,
                        95,
                        2300,
                        10,
                        PendingPitch.Zone.HEART,
                        2,
                        2,
                        10,
                        10,
                        0,
                        0);

        var baseline =
                new MatchupResolver(new FixedDiceRoller().integers(9, 14))
                        .resolveSwing(
                                batter,
                                pitcher,
                                fastball,
                                swing,
                                attack,
                                heartPitch,
                                stadium,
                                new MatchupResolver.SwingContext(
                                        0, 0, false, false, null, null, false));
        var bothCorrect =
                new MatchupResolver(new FixedDiceRoller().integers(9, 14))
                        .resolveSwing(
                                batter,
                                pitcher,
                                fastball,
                                swing,
                                attack,
                                heartPitch,
                                stadium,
                                new MatchupResolver.SwingContext(
                                        0,
                                        0,
                                        false,
                                        false,
                                        null,
                                        null,
                                        false,
                                        PitchPrediction.FASTBALL,
                                        2,
                                        2));
        var bothWrong =
                new MatchupResolver(new FixedDiceRoller().integers(9, 14))
                        .resolveSwing(
                                batter,
                                pitcher,
                                fastball,
                                swing,
                                attack,
                                heartPitch,
                                stadium,
                                new MatchupResolver.SwingContext(
                                        0,
                                        0,
                                        false,
                                        false,
                                        null,
                                        null,
                                        false,
                                        PitchPrediction.OFFSPEED,
                                        1,
                                        1));
        var offspeedOnBreaking =
                new MatchupResolver(new FixedDiceRoller().integers(9, 14))
                        .resolveSwing(
                                batter,
                                pitcher,
                                slider,
                                swing,
                                attack,
                                new PendingPitch(
                                        slider.id(),
                                        30,
                                        PitchPayload.PitchClass.BREAKING,
                                        85,
                                        2500,
                                        10,
                                        PendingPitch.Zone.HEART,
                                        2,
                                        2,
                                        10,
                                        10,
                                        0,
                                        0),
                                stadium,
                                new MatchupResolver.SwingContext(
                                        0,
                                        0,
                                        false,
                                        false,
                                        null,
                                        null,
                                        false,
                                        PitchPrediction.OFFSPEED,
                                        null,
                                        null));

        assertThat(bothCorrect.swingScore()).isEqualTo(baseline.swingScore() + 6);
        assertThat(bothCorrect.contact().traitEvBonus()).isEqualTo(4.0);
        assertThat(bothWrong.swingScore()).isEqualTo(baseline.swingScore() - 3);
        assertThat(offspeedOnBreaking.swingScore()).isEqualTo(baseline.swingScore() + 3);
        assertThat(offspeedOnBreaking.contact().traitEvBonus()).isEqualTo(2.0);
    }
}
