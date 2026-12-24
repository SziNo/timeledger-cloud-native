package io.github.szino.timeledger.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** The PostgreSQL of the integration tests: the same major version as production. */
public final class TestDatabase {

  /**
   * The local stack: the one place where the PostgreSQL image is pinned (Dependabot updates it).
   */
  static final Path COMPOSE = Path.of("../compose.yaml");

  /** Every image line of a PostgreSQL service, pinned or not. */
  private static final Pattern POSTGRES =
      Pattern.compile("^\\s+image:\\s+(postgres[:@]\\S*)\\s*$", Pattern.MULTILINE);

  private static final Pattern PINNED = Pattern.compile("postgres:[^@\\s]+@sha256:[0-9a-f]{64}");

  /**
   * The image of apps/compose.yaml (tag and digest), so the tests and the stack never differ: every
   * PostgreSQL service there must name the same pinned image.
   */
  public static final String REFERENCE = postgresImage(read(COMPOSE));

  /** Pinned by digest, so every run uses the same image. */
  public static final DockerImageName IMAGE =
      DockerImageName.parse("postgres@" + REFERENCE.substring(REFERENCE.indexOf('@') + 1))
          .asCompatibleSubstituteFor("postgres");

  private TestDatabase() {}

  /** The one pinned PostgreSQL image of a compose file; refuses none, an unpinned one, or two. */
  static String postgresImage(String compose) {
    Matcher matcher = POSTGRES.matcher(compose);
    List<String> images = matcher.results().map(match -> match.group(1)).distinct().toList();
    if (images.size() != 1 || !PINNED.matcher(images.getFirst()).matches()) {
      throw new IllegalStateException(
          "apps/compose.yaml must name exactly one PostgreSQL image, pinned by digest: " + images);
    }
    return images.getFirst();
  }

  private static String read(Path file) {
    try {
      return Files.readString(file);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static PostgreSQLContainer newContainer() {
    return new PostgreSQLContainer(IMAGE);
  }

  /** Sets the TIMELEDGER_DB_* settings, as the environment variables would. */
  public static void register(DynamicPropertyRegistry registry, PostgreSQLContainer postgres) {
    registry.add("timeledger.db.host", postgres::getHost);
    registry.add("timeledger.db.port", () -> postgres.getMappedPort(5432));
    registry.add("timeledger.db.name", postgres::getDatabaseName);
    registry.add("timeledger.db.user", postgres::getUsername);
    registry.add("timeledger.db.password", postgres::getPassword);
    registry.add("timeledger.db.sslmode", () -> "disable");
  }
}
