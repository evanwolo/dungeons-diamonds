package com.dugoutsanddragons.exception;

public final class GameFinishedException extends RuntimeException {
    public GameFinishedException() {
        super("The game has already ended.");
    }
}
