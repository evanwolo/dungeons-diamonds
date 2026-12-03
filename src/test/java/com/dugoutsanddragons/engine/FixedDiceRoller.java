package com.dugoutsanddragons.engine;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

final class FixedDiceRoller implements DiceRoller {
    private final Deque<Integer> integers = new ArrayDeque<>();
    private final Deque<Double> uniforms = new ArrayDeque<>();
    private final Deque<Double> normals = new ArrayDeque<>();

    FixedDiceRoller integers(Integer... values) {
        integers.addAll(Arrays.asList(values));
        return this;
    }

    FixedDiceRoller uniforms(Double... values) {
        uniforms.addAll(Arrays.asList(values));
        return this;
    }

    FixedDiceRoller normals(Double... values) {
        normals.addAll(Arrays.asList(values));
        return this;
    }

    @Override
    public int nextInt(int bound) {
        int result = integers.removeFirst();
        if (result < 0 || result >= bound) {
            throw new AssertionError("Fixed integer outside requested range: " + result);
        }
        return result;
    }

    @Override
    public double nextDouble() {
        return uniforms.removeFirst();
    }

    @Override
    public double nextGaussian() {
        return normals.removeFirst();
    }
}
