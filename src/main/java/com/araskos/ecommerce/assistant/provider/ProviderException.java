package com.araskos.ecommerce.assistant.provider;

/**
 * A model provider failed or refused a call. The message is written by this application (never the
 * provider's raw error text), so it is safe to show to the person asking.
 */
public class ProviderException extends RuntimeException {

    private final int status;
    private final boolean retryable;

    public ProviderException(int status, String message, boolean retryable) {
        super(message);
        this.status = status;
        this.retryable = retryable;
    }

    /** The HTTP status the provider answered with, or 0 when there was no answer (connection, timeout). */
    public int status() {
        return status;
    }

    public boolean retryable() {
        return retryable;
    }

    /** A safe message for an HTTP error status from a provider. */
    public static ProviderException forStatus(int status) {
        return switch (status) {
            case 401, 403 -> new ProviderException(status, "The model provider did not accept the configured credentials", false);
            case 404 -> new ProviderException(status, "The model provider does not know this model", false);
            case 408, 429 -> new ProviderException(status, "The model provider is busy. Try again in a moment.", true);
            case 400, 413, 422 -> new ProviderException(status, "The model provider rejected the request", false);
            default -> new ProviderException(status, "The model provider is not available right now", status >= 500);
        };
    }
}
