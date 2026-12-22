package com.settlex.exception;

/** The authenticated user is not allowed to perform this action (HTTP 403). */
public class ForbiddenOperationException extends RuntimeException {
    public ForbiddenOperationException(String message) {
        super(message);
    }
}
