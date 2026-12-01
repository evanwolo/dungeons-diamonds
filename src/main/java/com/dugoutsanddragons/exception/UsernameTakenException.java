package com.dugoutsanddragons.exception;

public class UsernameTakenException extends RuntimeException {
    public UsernameTakenException() {
        super("That username is already taken.");
    }
}
