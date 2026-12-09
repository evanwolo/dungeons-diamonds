package com.dugoutsanddragons.exception;

public final class NotYourTurnException extends RuntimeException {
    public NotYourTurnException() {
        super("It is not your turn.");
    }
}
