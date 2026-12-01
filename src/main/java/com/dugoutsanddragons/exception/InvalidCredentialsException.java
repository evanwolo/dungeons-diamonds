package com.dugoutsanddragons.exception;

public class InvalidCredentialsException extends RuntimeException {
    public InvalidCredentialsException() {
        super("Username or password is incorrect.");
    }
}
