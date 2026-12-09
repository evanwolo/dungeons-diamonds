package com.dugoutsanddragons.exception;

public final class GameAccessException extends RuntimeException {
    public enum Reason {
        NOT_FOUND,
        FORBIDDEN
    }

    private final Reason reason;

    public GameAccessException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
