package io.github.szino.timeledger.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Writes one log line per request, with stable field names that the dashboards are built on: {@code
 * method}, {@code path} (the route template), {@code status}, {@code durationMs}, {@code ip},
 * {@code tenant}, {@code requestId}. The logger name {@code timeledger.request} is stable too, so
 * it does not change when this class moves.
 */
public class RequestLogFilter extends OncePerRequestFilter {

  public static final String REQUEST_ID_HEADER = "X-Request-Id";
  public static final String REQUEST_ID_ATTRIBUTE = RequestLogFilter.class.getName() + ".requestId";
  public static final String UNMATCHED = "UNMATCHED";

  /** Set by the security filters to the token's tenant id, once the token is verified. */
  public static final String TENANT_ATTRIBUTE = RequestLogFilter.class.getName() + ".tenant";

  private static final Logger LOG = LoggerFactory.getLogger("timeledger.request");
  private static final Pattern VALID_REQUEST_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String requestId = requestId(request.getHeader(REQUEST_ID_HEADER));
    request.setAttribute(REQUEST_ID_ATTRIBUTE, requestId);
    response.setHeader(REQUEST_ID_HEADER, requestId);
    MDC.put("requestId", requestId);
    long start = System.nanoTime();
    int status = 0;
    try {
      chain.doFilter(request, response);
      status = response.getStatus();
    } catch (IOException | ServletException | RuntimeException e) {
      status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
      throw e;
    } finally {
      // Read only now: the DispatcherServlet sets the pattern when it picks the handler.
      Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
      LOG.atInfo()
          .setMessage("request")
          .addKeyValue("method", request.getMethod())
          .addKeyValue("path", pattern instanceof String template ? template : UNMATCHED)
          .addKeyValue("status", status)
          .addKeyValue("durationMs", (System.nanoTime() - start) / 1_000_000)
          .addKeyValue("ip", request.getRemoteAddr())
          // The tenant's id, never its name; empty without a verified token.
          .addKeyValue(
              "tenant",
              request.getAttribute(TENANT_ATTRIBUTE) instanceof String tenant ? tenant : "")
          .addKeyValue("requestId", requestId)
          .log();
      MDC.remove("requestId");
    }
  }

  /** Keeps a well-formed id from the gateway, so one request has one id end to end. */
  static String requestId(String incoming) {
    if (incoming != null && VALID_REQUEST_ID.matcher(incoming).matches()) {
      return incoming;
    }
    return UUID.randomUUID().toString();
  }
}
