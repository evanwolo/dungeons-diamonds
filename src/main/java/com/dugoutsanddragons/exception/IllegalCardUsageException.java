package com.dugoutsanddragons.exception;

public final class IllegalCardUsageException extends RuntimeException {
    public IllegalCardUsageException() {
        super("That card is not legal for this move.");
    }
}
