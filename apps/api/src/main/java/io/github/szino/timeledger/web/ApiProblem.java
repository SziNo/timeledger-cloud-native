package io.github.szino.timeledger.web;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * A refusal with a reason the client can act on, answered as a problem: a status, a type URI, a
 * sentence, and optionally an error per field ({@code errors: [{field, message}]}).
 */
public final class ApiProblem extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** The problem types of the API. */
  public static final String STALE = "urn:timeledger:problem:stale";

  public static final String NOT_FOUND = "about:blank";
  public static final String INVALID = "about:blank";

  private final HttpStatus status;
  private final String type;
  private final transient Map<String, String> fields;

  private ApiProblem(HttpStatus status, String type, String detail, Map<String, String> fields) {
    super(detail);
    this.status = status;
    this.type = type;
    this.fields = Map.copyOf(fields);
  }

  /** 404: not found in this tenant (another tenant's row is not found either). */
  public static ApiProblem notFound(String what) {
    return new ApiProblem(HttpStatus.NOT_FOUND, NOT_FOUND, what + " was not found.", Map.of());
  }

  /** 400 with one field's error. */
  public static ApiProblem invalid(String field, String message) {
    return new ApiProblem(
        HttpStatus.BAD_REQUEST,
        INVALID,
        "The request has invalid fields.",
        new LinkedHashMap<>(Map.of(field, message)));
  }

  /** 409: the row changed since the client read it. */
  public static ApiProblem stale() {
    return conflict(STALE, "Someone else changed this in the meantime. Load it again and retry.");
  }

  /** 409 with a type that names the rule. */
  public static ApiProblem conflict(String type, String detail) {
    return new ApiProblem(HttpStatus.CONFLICT, type, detail, Map.of());
  }

  /** 409 with a type that names the rule, about one field. */
  public static ApiProblem conflict(String type, String detail, String field, String message) {
    return new ApiProblem(HttpStatus.CONFLICT, type, detail, Map.of(field, message));
  }

  public HttpStatus status() {
    return status;
  }

  public String type() {
    return type;
  }

  public Map<String, String> fields() {
    return fields;
  }
}
