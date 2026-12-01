package com.dugoutsanddragons.exception;

public class InvalidNonceException extends RuntimeException {
    public InvalidNonceException() {
        super("Registration nonce is invalid or expired.");
    }
}
