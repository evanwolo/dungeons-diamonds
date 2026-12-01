package com.dugoutsanddragons.exception;

public class UnauthorizedException extends RuntimeException {
    public UnauthorizedException() {
        super("Authentication required.");
    }
}
