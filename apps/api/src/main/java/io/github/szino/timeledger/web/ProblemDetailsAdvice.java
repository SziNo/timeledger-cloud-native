package io.github.szino.timeledger.web;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every error of a controller as {@code application/problem+json} (RFC 9457), with the request's
 * id, and never a stack trace. Spring's base class covers the standard cases (404, 405, 415, bad
 * input); anything else becomes a plain 500.
 */
@RestControllerAdvice
class ProblemDetailsAdvice extends ResponseEntityExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(ProblemDetailsAdvice.class);

  /** A refusal from the API's rules (see {@link ApiProblem}). */
  @ExceptionHandler(ApiProblem.class)
  ResponseEntity<Object> apiProblem(ApiProblem exception, WebRequest request) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(exception.status(), exception.getMessage());
    if (!"about:blank".equals(exception.type())) {
      problem.setType(URI.create(exception.type()));
    }
    if (!exception.fields().isEmpty()) {
      problem.setProperty("errors", errors(exception.fields()));
    }
    return createResponseEntity(problem, new HttpHeaders(), exception.status(), request);
  }

  /**
   * Two edits of the same row at the same moment: the version check in the database refused the
   * second (the client's version was right when it was read). The same answer as a stale version.
   */
  @ExceptionHandler(OptimisticLockingFailureException.class)
  ResponseEntity<Object> optimisticLock(
      OptimisticLockingFailureException exception, WebRequest request) {
    return apiProblem(ApiProblem.stale(), request);
  }

  /** Bean validation of a request body: 400 with an error per field. */
  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    Map<String, String> fields = new TreeMap<>();
    for (FieldError error : exception.getBindingResult().getFieldErrors()) {
      fields.putIfAbsent(
          error.getField(),
          error.getDefaultMessage() == null ? "is invalid" : error.getDefaultMessage());
    }
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request has invalid fields.");
    problem.setProperty("errors", errors(fields));
    return createResponseEntity(problem, headers, HttpStatus.BAD_REQUEST, request);
  }

  private static List<Map<String, String>> errors(Map<String, String> fields) {
    return fields.entrySet().stream()
        .map(field -> Map.of("field", field.getKey(), "message", field.getValue()))
        .toList();
  }

  /** A role check of a controller ({@code @PreAuthorize}) that failed: 403, not a 500. */
  @ExceptionHandler(AccessDeniedException.class)
  ResponseEntity<Object> forbidden(AccessDeniedException exception, WebRequest request) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Your role does not allow this.");
    return createResponseEntity(problem, new HttpHeaders(), HttpStatus.FORBIDDEN, request);
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
    LOG.error("Unexpected error", exception);
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error happened.");
    return createResponseEntity(
        problem, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, request);
  }

  @Override
  protected ResponseEntity<Object> createResponseEntity(
      @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
    if (body instanceof ProblemDetail problem && request instanceof ServletWebRequest servlet) {
      addRequestId(problem, servlet.getRequest());
    }
    return super.createResponseEntity(body, headers, statusCode, request);
  }

  static void addRequestId(ProblemDetail problem, HttpServletRequest request) {
    if (request.getAttribute(RequestLogFilter.REQUEST_ID_ATTRIBUTE) instanceof String id) {
      problem.setProperty("requestId", id);
    }
  }
}
