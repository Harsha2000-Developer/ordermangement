package com.ecommerce.ordermanagement.error;

import com.ecommerce.ordermanagement.domain.ConflictException;
import com.ecommerce.ordermanagement.domain.DomainException;
import com.ecommerce.ordermanagement.domain.NotFoundException;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.TypeMismatchException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error into an RFC 9457 {@code application/problem+json} response.
 *
 * <p>Each problem carries a stable {@code code} clients can switch on and, when tracing is active,
 * the {@code traceId} to quote in support requests. Validation failures add a sorted
 * {@code violations} list. Unexpected errors never leak exception messages, which may contain
 * request or database values.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private final ObjectProvider<Tracer> tracer;

    /**
     * Creates the handler.
     *
     * @param tracer the tracer, if tracing is enabled
     */
    public ApiExceptionHandler(ObjectProvider<Tracer> tracer) {
        this.tracer = tracer;
    }

    /**
     * Maps business rule failures.
     *
     * @param exception the failure
     * @param request the current request
     * @return the problem response
     */
    @ExceptionHandler(DomainException.class)
    ResponseEntity<Object> handleDomain(DomainException exception, WebRequest request) {
        HttpStatus status = switch (exception) {
            case NotFoundException notFound -> HttpStatus.NOT_FOUND;
            case ConflictException conflict -> HttpStatus.CONFLICT;
        };
        ProblemDetail problem = problem(status, exception.getMessage(), exception.code());
        return handleExceptionInternal(exception, problem, new HttpHeaders(), status, request);
    }

    /**
     * Maps authorization failures raised by {@code @PreAuthorize}.
     *
     * @param exception the failure
     * @param request the current request
     * @return a 403 problem
     */
    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDenied(AccessDeniedException exception, WebRequest request) {
        ProblemDetail problem = problem(HttpStatus.FORBIDDEN, "The token does not allow this operation",
                "ACCESS_DENIED");
        return handleExceptionInternal(exception, problem, new HttpHeaders(), HttpStatus.FORBIDDEN, request);
    }

    /**
     * Maps a concurrent update that lost an optimistic-lock race.
     *
     * @param exception the failure
     * @param request the current request
     * @return a 409 problem
     */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<Object> handleOptimisticLock(OptimisticLockingFailureException exception, WebRequest request) {
        ProblemDetail problem = problem(HttpStatus.CONFLICT,
                "The resource was changed by another request. Read it again and retry.", "CONCURRENT_UPDATE");
        return handleExceptionInternal(exception, problem, new HttpHeaders(), HttpStatus.CONFLICT, request);
    }

    /**
     * Maps a database lock timeout.
     *
     * @return a 503 problem with {@code Retry-After}
     */
    @ExceptionHandler(PessimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> handleLockFailure() {
        ProblemDetail problem = problem(HttpStatus.SERVICE_UNAVAILABLE, "Resource is busy. Retry the same request.",
                "RESOURCE_BUSY");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "1")
                .body(problem);
    }

    /**
     * Maps validation failures on query parameters checked by {@code @Validated} controllers.
     *
     * @param exception the failure
     * @param request the current request
     * @return a 400 problem with violations
     */
    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<Object> handleConstraintViolation(ConstraintViolationException exception, WebRequest request) {
        List<Violation> violations = exception.getConstraintViolations().stream()
                .map(violation -> new Violation(leaf(violation.getPropertyPath().toString()), violation.getMessage()))
                .distinct().sorted(Violation.ORDER).toList();
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "Request validation failed", "VALIDATION_FAILED");
        problem.setProperty("violations", violations);
        return handleExceptionInternal(exception, problem, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Violation> violations = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> new Violation(error.getField(), getMessageSource() == null
                        ? error.getDefaultMessage()
                        : getMessageSource().getMessage(error, request.getLocale())))
                .distinct().sorted(Violation.ORDER).toList();
        ProblemDetail problem = problem(status, "Request validation failed", "VALIDATION_FAILED");
        problem.setProperty("violations", violations);
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Violation> violations = exception.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> new Violation(result.getMethodParameter().getParameterName(),
                                error.getDefaultMessage())))
                .distinct().sorted(Violation.ORDER).toList();
        ProblemDetail problem = problem(status, "Request validation failed", "VALIDATION_FAILED");
        problem.setProperty("violations", violations);
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = problem(status, "Request body is missing or has invalid JSON values", "MALFORMED_BODY");
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = problem(status, "Request parameter has an invalid value", "INVALID_PARAMETER");
        if (exception instanceof MethodArgumentTypeMismatchException argument) {
            problem.setProperty("parameter", argument.getName());
        }
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    /**
     * Last resort for unexpected errors. Logs an error ID and the exception type and origin only.
     *
     * @param exception the failure
     * @return a 500 problem with the error ID
     */
    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpected(Exception exception) {
        String errorId = UUID.randomUUID().toString();
        StackTraceElement[] trace = exception.getStackTrace();
        logger.error("Unexpected API error " + errorId + " (" + exception.getClass().getName() + ") at "
                + (trace.length == 0 ? "unknown" : trace[0]));
        ProblemDetail problem = problem(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred",
                "INTERNAL_ERROR");
        problem.setProperty("errorId", errorId);
        return problem;
    }

    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status,
            WebRequest request) {
        if (body instanceof ProblemDetail problem) {
            if (problem.getInstance() == null && request instanceof ServletWebRequest servletRequest) {
                problem.setInstance(URI.create(servletRequest.getRequest().getRequestURI()));
            }
            if (problem.getProperties() == null || !problem.getProperties().containsKey("code")) {
                problem.setProperty("code", HttpStatus.valueOf(status.value()).name());
            }
            addTraceId(problem);
        }
        return super.createResponseEntity(body, headers, status, request);
    }

    private ProblemDetail problem(HttpStatusCode status, String detail, String code) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        addTraceId(problem);
        return problem;
    }

    private void addTraceId(ProblemDetail problem) {
        Tracer current = tracer.getIfAvailable();
        Span span = current == null ? null : current.currentSpan();
        if (span != null) {
            problem.setProperty("traceId", span.context().traceId());
        }
    }

    private static String leaf(String path) {
        int dot = path.lastIndexOf('.');
        return dot < 0 ? path : path.substring(dot + 1);
    }

    /**
     * One failed constraint.
     *
     * @param field the request field or parameter
     * @param message what is wrong with it
     */
    public record Violation(String field, String message) {
        static final Comparator<Violation> ORDER =
                Comparator.comparing(Violation::field).thenComparing(Violation::message);
    }
}
