package com.dugoutsanddragons.model;

public record StadiumPayload(
        double lfLineDistFt,
        double lfAlleyDistFt,
        double cfDistFt,
        double rfAlleyDistFt,
        double rfLineDistFt,
        double lfWallHeightFt,
        double cfWallHeightFt,
        double rfWallHeightFt,
        double airDensityFactor,
        double windSpeedMph,
        int windDirectionDeg,
        SurfaceType surfaceType,
        double groundballSpeedMod,
        double outfieldRangeMod,
        int homeCrowdChaMod,
        int pitchRecognitionMod,
        String svgThemeKey)
        implements Card.Payload {
    public double getWallDistance(double angle) {
        return interpolate(
                angle, lfLineDistFt, lfAlleyDistFt, cfDistFt, rfAlleyDistFt, rfLineDistFt);
    }

    public double getWallHeight(double angle) {
        return interpolate(
                angle,
                lfWallHeightFt,
                (lfWallHeightFt + cfWallHeightFt) / 2,
                cfWallHeightFt,
                (cfWallHeightFt + rfWallHeightFt) / 2,
                rfWallHeightFt);
    }

    private static double interpolate(double angle, double... values) {
        double index = (Math.clamp(angle, -45, 45) + 45) / 22.5;
        int left = Math.min((int) index, values.length - 2);
        return values[left] + (index - left) * (values[left + 1] - values[left]);
    }

    public enum SurfaceType {
        NATURAL_GRASS,
        FAST_TURF,
        HARDPACK_DIRT
    }
}
