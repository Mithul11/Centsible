package com.centsible.app.web;

import com.centsible.app.security.ratelimit.RateLimitExceededException;
import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKeyReusedException;
import com.centsible.core.importing.email.GmailClient;
import com.centsible.core.money.CurrencyMismatchException;
import com.centsible.core.money.InvalidAmountException;
import com.centsible.core.money.MoneyOutOfRangeException;
import com.centsible.core.money.UnsupportedCurrencyException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * Maps errors to RFC 7807 problem details. Framework errors (validation, malformed JSON) are
 * handled by {@link ResponseEntityExceptionHandler}. Access-denied errors are deliberately not
 * handled here so Spring Security can answer them with 401/403.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ProblemDetail handleApiException(ApiException exception) {
        return ProblemDetail.forStatusAndDetail(exception.status(), exception.getMessage());
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleRateLimitExceeded(RateLimitExceededException exception) {
        return ResponseEntity.status(exception.status())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(exception.retryAfterSeconds()))
                .body(exception.toProblemDetail());
    }

    /** Also covers another user's resource, so existence is never revealed. */
    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail handleNotFound(NotFoundException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    /**
     * Domain rule violations, plus the money value-object errors (currency mismatch, unsupported currency,
     * malformed amount, result outside NUMERIC(19,4)). Their messages are written to be shown.
     */
    @ExceptionHandler({DomainValidationException.class, CurrencyMismatchException.class,
            UnsupportedCurrencyException.class, InvalidAmountException.class, MoneyOutOfRangeException.class})
    public ProblemDetail handleDomainValidation(RuntimeException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    /**
     * Bean Validation on method parameters through the {@code @Validated} method interceptor (Spring 6.2's built-in
     * {@code HandlerMethodValidationException} is already a 400 via {@link ResponseEntityExceptionHandler}). Only the
     * names of the invalid parameters are reported; the rejected values are never echoed.
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ProblemDetail handleConstraintViolation(ConstraintViolationException exception) {
        String parameters = exception.getConstraintViolations().stream()
                .map(ApiExceptionHandler::parameterName)
                .distinct()
                .sorted()
                .collect(Collectors.joining(", "));
        String detail = parameters.isEmpty() ? "The request is invalid."
                : "Invalid request parameter(s): " + parameters + ".";
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
    }

    private static String parameterName(ConstraintViolation<?> violation) {
        Path path = violation.getPropertyPath();
        String last = null;
        if (path != null) {
            last = StreamSupport.stream(path.spliterator(), false).reduce((first, second) -> second)
                    .map(Path.Node::getName).orElse(null);
        }
        return last == null || last.isBlank() ? "request" : last;
    }

    /** Gmail failures: a fixed message, so no token, code or email content can reach the response. */
    @ExceptionHandler(GmailClient.GmailClientException.class)
    public ProblemDetail handleGmailFailure(GmailClient.GmailClientException exception) {
        log.warn("Gmail call failed");
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "Gmail could not be reached; try again later.");
    }

    @ExceptionHandler(ConflictException.class)
    public ProblemDetail handleConflict(ConflictException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    /** Same key, different request: 422, as in the IETF Idempotency-Key header draft. */
    @ExceptionHandler(IdempotencyKeyReusedException.class)
    public ProblemDetail handleIdempotencyKeyReused(IdempotencyKeyReusedException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage());
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ProblemDetail handleOptimisticLock(OptimisticLockingFailureException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "The resource was changed by another request; reload and try again.");
    }

    /** A database constraint caught what code did not (e.g. a concurrent second reversal). No SQL is leaked. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleDataIntegrityViolation(DataIntegrityViolationException exception) {
        log.warn("Data integrity violation: {}", exception.getMostSpecificCause().getClass().getSimpleName());
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The request conflicts with existing data.");
    }
}
