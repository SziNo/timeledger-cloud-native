package io.github.szino.timeledger.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RequestIdTest {

  @Test
  void keepsAWellFormedIdFromTheGateway() {
    assertThat(RequestLogFilter.requestId("abc-123-DEF")).isEqualTo("abc-123-DEF");
  }

  @Test
  void replacesAMissingOrMalformedId() {
    for (String bad : new String[] {null, "", "a b", "x\ny", "<script>", "a".repeat(65)}) {
      String id = RequestLogFilter.requestId(bad);
      assertThat(id).isNotEqualTo(bad).matches("[0-9a-f-]{36}");
    }
  }
}
