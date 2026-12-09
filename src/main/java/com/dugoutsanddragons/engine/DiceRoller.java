package com.dugoutsanddragons.engine;

public interface DiceRoller {
    int nextInt(int bound);

    double nextDouble();

    double nextGaussian();

    default int rollD20() {
        return nextInt(20) + 1;
    }
}
