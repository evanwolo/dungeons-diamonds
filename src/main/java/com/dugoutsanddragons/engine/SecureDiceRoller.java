package com.dugoutsanddragons.engine;

import java.security.SecureRandom;

public final class SecureDiceRoller implements DiceRoller {
    private final SecureRandom source = new SecureRandom();

    @Override
    public int nextInt(int bound) {
        return source.nextInt(bound);
    }

    @Override
    public double nextDouble() {
        return source.nextDouble();
    }

    @Override
    public double nextGaussian() {
        return source.nextGaussian();
    }
}
