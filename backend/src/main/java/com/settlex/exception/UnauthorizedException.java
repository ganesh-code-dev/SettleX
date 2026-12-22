package com.settlex.exception;

/** Authentication failed or the token is no longer valid (HTTP 401). */
public class UnauthorizedException extends RuntimeException {
    public UnauthorizedException(String message) {
        super(message);
    }
}
