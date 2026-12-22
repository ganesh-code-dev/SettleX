package com.settlex.exception;

/** Input is well-formed JSON but breaks a business or financial rule (HTTP 422). */
public class BusinessRuleException extends RuntimeException {
    public BusinessRuleException(String message) {
        super(message);
    }
}
