package com.dugoutsanddragons.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.dugoutsanddragons.model.BatterPayload.Handedness;
import com.dugoutsanddragons.model.PlayPayload;
import com.dugoutsanddragons.model.StadiumPayload;

import org.junit.jupiter.api.Test;

class BattedBallPhysicsTest {
    @Test
    void calculatesLaunchAndSpinFromFixedDraws() {
        var ball = physics().simulate(contact(13, null), stadium(0, 0));
        assertThat(ball.exitVelocityMph()).isCloseTo(89.9, within(0.00001));
        assertThat(ball.launchAngleDeg()).isEqualTo(21);
        assertThat(ball.sprayAngleDeg()).isEqualTo(-10);
        assertThat(ball.backspinRpm()).isEqualTo(2250);
        assertThat(ball.hangTimeSec()).isPositive().isLessThanOrEqualTo(10);
        assertThat(ball.apexHeightFt()).isGreaterThan(3);
    }

    @Test
    void windChangesCarryInExpectedDirection() {
        var headwind = physics().simulate(contact(24, null), stadium(12, 180));
        var tailwind = physics().simulate(contact(24, null), stadium(12, 0));
        assertThat(tailwind.carryDistanceFt()).isGreaterThan(headwind.carryDistanceFt());
    }

    @Test
    void buntRemainsSlowAndGroundRollDoesNotOverwriteCarry() {
        var ball = physics().simulate(contact(-15, PlayPayload.SpecialRule.BUNT), stadium(0, 0));
        assertThat(ball.exitVelocityMph()).isCloseTo(39.78, within(0.00001));
        assertThat(Math.hypot(ball.landingXFt(), ball.landingYFt()))
                .isCloseTo(ball.exitVelocityMph() * 1.6, within(0.00001))
                .isGreaterThan(ball.carryDistanceFt());
        assertThat(ball.heightAtWallFt()).isZero();
    }

    static StadiumPayload stadium(double wind, int direction) {
        return new StadiumPayload(
                330,
                375,
                405,
                375,
                330,
                10,
                10,
                10,
                1,
                wind,
                direction,
                StadiumPayload.SurfaceType.NATURAL_GRASS,
                1,
                1,
                0,
                0,
                "ironworks");
    }

    private BattedBallPhysics physics() {
        return new BattedBallPhysics(new FixedDiceRoller().uniforms(0.5).normals(0.0, 0.0));
    }

    private BattedBallPhysics.Contact contact(double bias, PlayPayload.SpecialRule rule) {
        var play =
                new PlayPayload(
                        PlayPayload.Side.OFFENSE,
                        PlayPayload.Tier.BASIC,
                        "CONTACT_SWING",
                        0,
                        0,
                        bias,
                        0,
                        0,
                        rule);
        return new BattedBallPhysics.Contact(
                90, 2100, 1, 8, false, 0, Handedness.R, 3, play, 0, 0, false, true);
    }
}
