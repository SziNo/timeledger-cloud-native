package io.github.szino.timeledger.support;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes that exist only in the tests (src/test, never in the jar). They go through the same
 * DispatcherServlet, filters and "/api" paths as the real controllers. Phase A4 repeats the
 * route-template checks with real routes.
 */
@RestController
public class TestRoutesController {

  public record Item(long id) {}

  @GetMapping("/api/test-items/{id}")
  public Item item(@PathVariable long id) {
    return new Item(id);
  }

  @GetMapping("/api/test-slow")
  public String slow(@RequestParam long millis) throws InterruptedException {
    Thread.sleep(millis);
    return "done";
  }

  @GetMapping("/api/test-fail")
  public String fail() {
    throw new IllegalStateException("secret internal detail");
  }

  // The role hierarchy, through the real security rules (these routes need a token).

  @GetMapping("/api/test-roles/admin")
  @PreAuthorize("hasRole('ADMIN')")
  public String adminOnly() {
    return "admin";
  }

  @GetMapping("/api/test-roles/manager")
  @PreAuthorize("hasRole('MANAGER')")
  public String managerOnly() {
    return "manager";
  }
}
