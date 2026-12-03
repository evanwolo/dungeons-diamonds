package com.dugoutsanddragons.engine;

import java.util.random.RandomGenerator;
import java.util.random.RandomGeneratorFactory;

public final class SeededDiceRoller implements DiceRoller {
    private final RandomGenerator source;

    public SeededDiceRoller(long seed) {
        source = RandomGeneratorFactory.of("Random").create(seed);
    }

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
