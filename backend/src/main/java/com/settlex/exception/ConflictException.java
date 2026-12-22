package com.settlex.exception;

/** The request conflicts with the current state (duplicate, concurrent change, in-flight request) (HTTP 409). */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) {
        super(message);
    }
}
