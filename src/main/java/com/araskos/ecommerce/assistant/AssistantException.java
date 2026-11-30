package com.araskos.ecommerce.assistant;

import org.springframework.http.HttpStatus;

/** A question that cannot be answered right now; sent as a problem response before any answer streams. */
public class AssistantException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public AssistantException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    static AssistantException notAvailable(ModelCatalog.State state) {
        return state == ModelCatalog.State.DISABLED
                ? new AssistantException(HttpStatus.SERVICE_UNAVAILABLE, "disabled", "The assistant is turned off")
                : new AssistantException(HttpStatus.SERVICE_UNAVAILABLE, "not_configured", "The assistant is not configured");
    }
}
