package com.araskos.ecommerce.common;

/**
 * Thrown when a request is valid but breaks a business rule
 * (for example: selling more items than there are in stock).
 */
public class BusinessException extends RuntimeException {
    public BusinessException(String message) {
        super(message);
    }
}
