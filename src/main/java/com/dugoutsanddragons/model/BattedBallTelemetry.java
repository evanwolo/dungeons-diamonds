package com.dugoutsanddragons.model;

public record BattedBallTelemetry(double exitVelocityMph, double launchAngleDeg, double sprayAngleDeg,
                                  int backspinRpm, double carryDistanceFt, double hangTimeSec,
                                  double apexHeightFt, double heightAtWallFt,
                                  double landingXFt, double landingYFt) {
}
