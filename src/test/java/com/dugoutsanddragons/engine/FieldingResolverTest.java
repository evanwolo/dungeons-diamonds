package com.dugoutsanddragons.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.dugoutsanddragons.model.BattedBallTelemetry;
import com.dugoutsanddragons.model.PlayPayload.SpecialRule;

import org.junit.jupiter.api.Test;

class FieldingResolverTest {
    private final FieldingResolver.Situation runners =
            new FieldingResolver.Situation(10, 0, 0, true, true, null, null, null);

    @Test
    void checksHardHitSingleBeforeConsideringDoublePlay() {
        assertThat(resolve(ball(108, 0, 15, 0, 160), new FixedDiceRoller().integers(10), runners))
                .isEqualTo(FieldingResolver.Outcome.SINGLE);
        assertThat(
                        resolve(
                                ball(108, 0, 15, 0, 160),
                                new FixedDiceRoller().integers(2, 18),
                                runners))
                .isEqualTo(FieldingResolver.Outcome.DOUBLE_PLAY);
    }

    @Test
    void hitAndRunPreventsSecondOutAfterFieldingGrounder() {
        var hitAndRun =
                new FieldingResolver.Situation(
                        10, 0, 0, true, true, SpecialRule.HIT_AND_RUN, null, null);
        assertThat(resolve(ball(90, 0, 15, 0, 140), new FixedDiceRoller().integers(2), hitAndRun))
                .isEqualTo(FieldingResolver.Outcome.GROUNDOUT);
    }

    @Test
    void flyBallCatchRadiusIncludesBoundaryAndAllowsSacrifice() {
        assertThat(resolve(ball(90, 25, 250, 0, 250), new FixedDiceRoller(), runners))
                .isEqualTo(FieldingResolver.Outcome.SACRIFICE_FLY);
        assertThat(resolve(ball(90, 25, 249.9, 0, 249.9), new FixedDiceRoller(), runners))
                .isEqualTo(FieldingResolver.Outcome.SINGLE);
    }

    @Test
    void wallClearanceIsStrictAndTakesPriorityOverLaunchClass() {
        assertThat(resolve(ball(110, 55, 405, 10, 405), new FixedDiceRoller(), runners))
                .isEqualTo(FieldingResolver.Outcome.DOUBLE);
        assertThat(resolve(ball(110, 55, 405, 10.01, 405), new FixedDiceRoller(), runners))
                .isEqualTo(FieldingResolver.Outcome.HOME_RUN);
    }

    @Test
    void usesPositionSpecificInfielderAndOutfielderDexModifiers() {
        var defense = new FieldingResolver.FieldDefense(0, 0, 0, -2, 4, 4, 0, 0, 0);
        var situational =
                new FieldingResolver.Situation(10, 0, 0, false, false, null, null, null, defense);
        var shortstopGrounder = new BattedBallTelemetry(90, 0, -10, 2000, 140, 1, 10, 0, -24, 138);
        var thirdBaseGrounder = new BattedBallTelemetry(90, 0, -30, 2000, 140, 1, 10, 0, -70, 121);
        assertThat(resolve(shortstopGrounder, new FixedDiceRoller().integers(14), situational))
                .isEqualTo(FieldingResolver.Outcome.GROUNDOUT);
        assertThat(resolve(thirdBaseGrounder, new FixedDiceRoller().integers(14), situational))
                .isEqualTo(FieldingResolver.Outcome.SINGLE);

        var leftFieldFly = new BattedBallTelemetry(95, 30, -28, 2200, 285, 3, 45, 0, -134, 252);
        var centerFieldFly = new BattedBallTelemetry(95, 30, 0, 2200, 240, 3, 45, 0, 0, 240);
        assertThat(resolve(leftFieldFly, new FixedDiceRoller(), situational))
                .isEqualTo(FieldingResolver.Outcome.FLYOUT);
        assertThat(resolve(centerFieldFly, new FixedDiceRoller(), situational))
                .isEqualTo(FieldingResolver.Outcome.SINGLE);
    }

    private FieldingResolver.Outcome resolve(
            BattedBallTelemetry ball, FixedDiceRoller dice, FieldingResolver.Situation situation) {
        return new FieldingResolver(dice)
                .resolve(ball, BattedBallPhysicsTest.stadium(0, 0), situation);
    }

    private BattedBallTelemetry ball(
            double ev, double launch, double carry, double height, double y) {
        return new BattedBallTelemetry(ev, launch, 0, 2000, carry, 1, 10, height, 0, y);
    }
}
