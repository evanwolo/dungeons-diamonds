package com.dugoutsanddragons.exception;

public final class LobbyException extends RuntimeException {
    public enum Reason {
        SELF_CHALLENGE,
        TARGET_UNAVAILABLE,
        DUPLICATE_CHALLENGE,
        FORBIDDEN,
        CHALLENGE_NOT_PENDING,
        VALIDATION_ERROR
    }

    private final Reason reason;

    public LobbyException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
