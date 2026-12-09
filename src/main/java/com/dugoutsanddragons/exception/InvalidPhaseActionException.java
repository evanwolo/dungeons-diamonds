package com.dugoutsanddragons.exception;

public final class InvalidPhaseActionException extends RuntimeException {
    public InvalidPhaseActionException() {
        super("That action is not valid in the current phase.");
    }
}
