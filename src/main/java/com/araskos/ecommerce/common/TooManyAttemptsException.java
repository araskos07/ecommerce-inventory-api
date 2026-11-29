package com.araskos.ecommerce.common;

/** Too many attempts in a short time; answered with 429 Too Many Requests. */
public class TooManyAttemptsException extends RuntimeException {
    public TooManyAttemptsException(String message) {
        super(message);
    }
}
