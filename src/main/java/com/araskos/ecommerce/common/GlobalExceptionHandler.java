package com.araskos.ecommerce.common;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns exceptions into consistent JSON error responses (RFC 9457 "problem details").
 * Anything unexpected is logged with its request id and answered with a 500 that carries the same id
 * as "reference", so a person can quote it; no stack trace or internal detail ever reaches the client.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @org.springframework.beans.factory.annotation.Autowired
    private com.araskos.ecommerce.operability.OperationalMetrics metrics;

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // Security decides these itself (401 / 403); never turn them into a 500
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ProblemDetail handleDenied() {
        return problem(HttpStatus.FORBIDDEN, "Your account does not have access to this action");
    }

    @ExceptionHandler(org.springframework.security.core.AuthenticationException.class)
    public ProblemDetail handleUnauthenticated() {
        return problem(HttpStatus.UNAUTHORIZED, "Please sign in to continue");
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadable() {
        return problem(HttpStatus.BAD_REQUEST, "The request body is not valid JSON");
    }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleTypeMismatch(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException ex) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid value for " + ex.getName());
    }

    @ExceptionHandler(Exception.class)
    public org.springframework.http.ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        // Spring's own web errors (405, 404 for a missing route, 415...) keep their status and message
        if (ex instanceof org.springframework.web.ErrorResponse error) {
            if (error.getStatusCode().value() == 409 && metrics != null) metrics.conflict();
            return org.springframework.http.ResponseEntity.status(error.getStatusCode()).body(error.getBody());
        }
        String reference = org.slf4j.MDC.get("requestId");
        log.error("Unexpected error (reference {})", LogSanitizer.sanitize(reference), ex);
        ProblemDetail problem = problem(HttpStatus.INTERNAL_SERVER_ERROR,
                "Something went wrong on our side. Please try again.");
        problem.setProperty("reference", reference);
        return org.springframework.http.ResponseEntity.internalServerError().body(problem);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ProblemDetail handleNotFound(ResourceNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(DuplicateResourceException.class)
    public ProblemDetail handleDuplicate(DuplicateResourceException ex) {
        return problem(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(AuthenticationFailedException.class)
    public ProblemDetail handleAuthentication(AuthenticationFailedException ex) {
        return problem(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    @ExceptionHandler(org.springframework.dao.OptimisticLockingFailureException.class)
    public ProblemDetail handleConcurrentChange() {
        return problem(HttpStatus.CONFLICT, "Someone else changed this at the same time. Reload and try again.");
    }

    @ExceptionHandler(CrossSiteRequestException.class)
    public ProblemDetail handleCrossSite(CrossSiteRequestException ex) {
        return problem(HttpStatus.FORBIDDEN, ex.getMessage());
    }

    @ExceptionHandler(TooManyAttemptsException.class)
    public ProblemDetail handleTooMany(TooManyAttemptsException ex) {
        return problem(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
    }

    @ExceptionHandler(BusinessException.class)
    public ProblemDetail handleBusiness(BusinessException ex) {
        return problem(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleBadRequest(IllegalArgumentException ex) {
        return problem(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleIntegrity() {
        return problem(HttpStatus.CONFLICT, "The request conflicts with existing data");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ProblemDetail handleUploadSize() {
        return problem(HttpStatus.BAD_REQUEST, "Images can be at most 3 MB");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(e -> errors.putIfAbsent(e.getField(), e.getDefaultMessage()));
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "Validation failed");
        problem.setProperty("errors", errors);
        return problem;
    }

    private ProblemDetail problem(HttpStatus status, String detail) {
        if (status == HttpStatus.CONFLICT && metrics != null) metrics.conflict();
        return ProblemDetail.forStatusAndDetail(status, detail);
    }
}
