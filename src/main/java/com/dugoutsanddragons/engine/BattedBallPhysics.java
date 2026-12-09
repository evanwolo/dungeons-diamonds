package com.dugoutsanddragons.engine;

import com.dugoutsanddragons.model.BattedBallTelemetry;
import com.dugoutsanddragons.model.BatterPayload.Handedness;
import com.dugoutsanddragons.model.PlayPayload;
import com.dugoutsanddragons.model.StadiumPayload;

public final class BattedBallPhysics {
    private static final double STEP_SECONDS = 0.02;
    private static final int MAX_STEPS = 500;
    private static final double GRAVITY = 32.174;
    private static final double MPH_TO_FPS = 1.4666667;
    private static final double K_DRAG = 0.0012;
    private static final double K_LIFT = 4.2e-5;
    private final DiceRoller dice;

    public BattedBallPhysics(DiceRoller dice) {
        this.dice = dice;
    }

    public record Contact(
            double pitchVelocityMph,
            int pitchSpinRpm,
            int zoneRow,
            double verticalBreakIn,
            boolean bottomFallsOut,
            int batterStrengthMod,
            Handedness handedness,
            int margin,
            PlayPayload play,
            double equipmentEvBonus,
            double traitEvBonus,
            boolean sweetSpot,
            boolean gapPower) {}

    public BattedBallTelemetry simulate(Contact contact, StadiumPayload stadium) {
        var play = contact.play();
        double rawEv =
                68
                        + 0.18 * contact.pitchVelocityMph()
                        + 2.4 * contact.batterStrengthMod()
                        + 1.4 * contact.margin()
                        + play.evModMph()
                        + contact.equipmentEvBonus()
                        + contact.traitEvBonus()
                        + (dice.nextDouble() * 6 - 3);
        if (contact.sweetSpot() && contact.margin() >= 5) {
            rawEv += 2;
        }
        double exitVelocity =
                play.specialRule() == PlayPayload.SpecialRule.BUNT
                        ? Math.clamp(rawEv * 0.45, 30, 48)
                        : Math.clamp(rawEv, 50, 118);

        double heightShift = contact.zoneRow() <= 1 ? 6 : contact.zoneRow() >= 3 ? -7 : 0;
        double breakShift = contact.verticalBreakIn() * 0.25 + (contact.bottomFallsOut() ? -10 : 0);
        double sigma = Math.max(5, 16 - 1.3 * contact.margin());
        double launch =
                Math.clamp(
                        play.laBiasDeg() + heightShift + breakShift + dice.nextGaussian() * sigma,
                        -25,
                        75);
        if (launch >= 10 && launch < 25 && contact.gapPower()) {
            exitVelocity = Math.clamp(exitVelocity + 1.5, 50, 118);
        }

        double pullBias =
                switch (contact.handedness()) {
                    case R -> -10;
                    case L -> 10;
                    case S -> 0;
                };
        double spray = Math.clamp(pullBias + dice.nextGaussian() * 18, -45, 45);
        int spin =
                (int)
                        Math.round(
                                Math.clamp(
                                        1200 + 35 * launch + 0.15 * contact.pitchSpinRpm(),
                                        -1500,
                                        3500));
        return integrate(exitVelocity, launch, spray, spin, stadium);
    }

    private BattedBallTelemetry integrate(
            double exitVelocity, double launch, double spray, int spin, StadiumPayload stadium) {
        double launchRadians = Math.toRadians(launch);
        double sprayRadians = Math.toRadians(spray);
        double speed = exitVelocity * MPH_TO_FPS;
        double horizontal = speed * Math.cos(launchRadians);
        double vx = horizontal * Math.sin(sprayRadians);
        double vy = horizontal * Math.cos(sprayRadians);
        double vz = speed * Math.sin(launchRadians);
        double wind = stadium.windSpeedMph() * MPH_TO_FPS;
        double windDirection = Math.toRadians(stadium.windDirectionDeg());
        double wx = wind * Math.sin(windDirection);
        double wy = wind * Math.cos(windDirection);
        double wallDistance = stadium.getWallDistance(spray);

        double x = 0, y = 0, z = 3, time = 0;
        double apex = z, heightAtWall = 0;
        boolean crossedWall = false;
        for (int step = 0; step < MAX_STEPS && z > 0; step++) {
            double previousRadius = Math.hypot(x, y);
            double previousZ = z;
            double relativeX = vx - wx, relativeY = vy - wy;
            double relativeSpeed =
                    Math.sqrt(relativeX * relativeX + relativeY * relativeY + vz * vz);
            double scaledSpeed = stadium.airDensityFactor() * relativeSpeed;
            vx += (-K_DRAG * scaledSpeed * relativeX) * STEP_SECONDS;
            vy += (-K_DRAG * scaledSpeed * relativeY) * STEP_SECONDS;
            vz +=
                    (-GRAVITY - K_DRAG * scaledSpeed * vz + K_LIFT * scaledSpeed * spin)
                            * STEP_SECONDS;
            x += vx * STEP_SECONDS;
            y += vy * STEP_SECONDS;
            z += vz * STEP_SECONDS;
            time += STEP_SECONDS;
            apex = Math.max(apex, z);

            double radius = Math.hypot(x, y);
            if (!crossedWall && radius >= wallDistance) {
                double fraction =
                        (wallDistance - previousRadius) / Math.max(1e-9, radius - previousRadius);
                heightAtWall = Math.max(0, previousZ + fraction * (z - previousZ));
                crossedWall = true;
            }
        }

        double carry = Math.hypot(x, y);
        if (launch < 10) {
            double roll = Math.clamp(exitVelocity * 1.6 * stadium.groundballSpeedMod(), 60, 210);
            x = roll * Math.sin(sprayRadians);
            y = roll * Math.cos(sprayRadians);
        }
        return new BattedBallTelemetry(
                exitVelocity, launch, spray, spin, carry, time, apex, heightAtWall, x, y);
    }
}
