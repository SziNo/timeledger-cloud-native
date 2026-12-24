package io.github.szino.timeledger.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

/** The committed realm file is the one the demo data makes (see {@link KeycloakRealm}). */
class KeycloakRealmTest {

  @Test
  void theCommittedRealmFileMatchesTheDemoMembers() throws IOException {
    String expected = KeycloakRealm.json();
    if (Boolean.getBoolean("timeledger.realm.write")) {
      Files.writeString(KeycloakRealm.FILE, expected);
    }
    assertThat(Files.readString(KeycloakRealm.FILE))
        .as("Regenerate with: ./mvnw test -Dtest=KeycloakRealmTest -Dtimeledger.realm.write=true")
        .isEqualTo(expected);
  }
}
