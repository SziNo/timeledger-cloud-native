package io.github.szino.timeledger.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes an {@code application/problem+json} answer from a servlet filter, where the controllers'
 * error handling does not reach (for example a refused token). Same fields as the controllers'
 * problems, the request's id included.
 */
public final class Problems {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private Problems() {}

  /**
   * Writes the problem.
   *
   * @param type a URI that names the kind of problem; {@code about:blank} when the status says it
   */
  public static void write(
      HttpServletRequest request,
      HttpServletResponse response,
      HttpStatus status,
      String type,
      String detail)
      throws IOException {
    Map<String, Object> problem = new LinkedHashMap<>();
    // Like the controllers' problems: "about:blank" is the default and is left out.
    if (!"about:blank".equals(type)) {
      problem.put("type", type);
    }
    problem.put("title", status.getReasonPhrase());
    problem.put("status", status.value());
    problem.put("detail", detail);
    problem.put("instance", request.getRequestURI());
    if (request.getAttribute(RequestLogFilter.REQUEST_ID_ATTRIBUTE) instanceof String id) {
      problem.put("requestId", id);
    }
    response.setStatus(status.value());
    // JSON is UTF-8 by definition (RFC 8259): no charset parameter, like the controllers' answers.
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    JSON.writeValue(response.getOutputStream(), problem);
  }
}
