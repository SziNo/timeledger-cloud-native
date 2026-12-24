package io.github.szino.timeledger.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The tenant reaches the database in one place only. A source scan, not ArchUnit: the strings that
 * matter are SQL text, which ArchUnit's view of the byte code does not show.
 */
class TenantSettingInOnePlaceTest {

  @Test
  void onlyTheTransactionManagerSetsTheTenant() throws IOException {
    try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
      List<String> found =
          files
              .filter(file -> file.toString().endsWith(".java"))
              .filter(TenantSettingInOnePlaceTest::mentionsTheSetting)
              .map(file -> file.getFileName().toString())
              .toList();
      assertThat(found).containsExactly("TenantAwareJpaTransactionManager.java");
    }
  }

  private static boolean mentionsTheSetting(Path file) {
    try {
      String source = Files.readString(file);
      return source.contains("set_config") || source.contains("app.tenant_id");
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
