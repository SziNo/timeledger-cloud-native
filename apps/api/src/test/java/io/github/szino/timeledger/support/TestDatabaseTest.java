package io.github.szino.timeledger.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class TestDatabaseTest {

  private static final String DIGEST =
      "sha256:5bf055c7e002b432aea71501b03b09c53097f68e4456a87529efb48637fae579";

  @Test
  void theTestsUseTheImageOfTheLocalStack() {
    assertThat(TestDatabase.REFERENCE).matches("postgres:18\\.\\d+@sha256:[0-9a-f]{64}");
    assertThat(TestDatabase.IMAGE.asCanonicalNameString())
        .endsWith(TestDatabase.REFERENCE.substring(TestDatabase.REFERENCE.indexOf('@')));
  }

  @Test
  void takesTheOnePinnedImageOfSeveralServices() {
    String compose =
        """
        services:
          postgres:
            image: postgres:18.7@%1$s
          db-bootstrap:
            image: postgres:18.7@%1$s
          keycloak:
            build: api/dev/keycloak
        """
            .formatted(DIGEST);
    assertThat(TestDatabase.postgresImage(compose)).isEqualTo("postgres:18.7@" + DIGEST);
  }

  @Test
  void refusesTwoDifferentImages() {
    String compose =
        """
          postgres:
            image: postgres:18.7@%s
          db-bootstrap:
            image: postgres:18.8@%s
        """
            .formatted(DIGEST, DIGEST.replace('5', '6'));
    assertThatThrownBy(() -> TestDatabase.postgresImage(compose))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void refusesAnImageWithoutADigest() {
    assertThatThrownBy(() -> TestDatabase.postgresImage("  postgres:\n    image: postgres:18.7\n"))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> TestDatabase.postgresImage("services: {}\n"))
        .isInstanceOf(IllegalStateException.class);
  }
}
