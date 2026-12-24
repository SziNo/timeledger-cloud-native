package io.github.szino.timeledger.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

class TrustedProxiesTest {

  @Test
  void matchesAddressesInsideTheRange() {
    TrustedProxies proxies = TrustedProxies.parse(List.of("172.16.0.0/12"));
    assertThat(proxies.contains(ip("172.16.0.1"))).isTrue();
    assertThat(proxies.contains(ip("172.31.255.255"))).isTrue();
    assertThat(proxies.contains(ip("172.32.0.0"))).isFalse();
    assertThat(proxies.contains(ip("172.15.255.255"))).isFalse();
  }

  @Test
  void handlesTheEdgesOfThePrefixLength() {
    assertThat(TrustedProxies.parse(List.of("203.0.113.10/32")).contains(ip("203.0.113.10")))
        .isTrue();
    assertThat(TrustedProxies.parse(List.of("203.0.113.10/32")).contains(ip("203.0.113.11")))
        .isFalse();
    assertThat(TrustedProxies.parse(List.of("0.0.0.0/0")).contains(ip("198.51.100.1"))).isTrue();
  }

  @Test
  void neverMixesIpv4AndIpv6() {
    assertThat(TrustedProxies.parse(List.of("::/0")).contains(ip("10.0.0.1"))).isFalse();
    assertThat(TrustedProxies.parse(List.of("fc00::/7")).contains(ip("fd12::1"))).isTrue();
  }

  @Test
  void refusesAnInvalidRangeAndNamesTheSetting() {
    for (String bad : List.of("10.0.0.0", "10.0.0.0/33", "10.0.0.0/x", "example.com/8", "")) {
      assertThatThrownBy(() -> TrustedProxies.parse(List.of(bad)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("TIMELEDGER_TRUSTED_PROXIES");
    }
  }

  private static InetAddress ip(String text) {
    return InetAddress.ofLiteral(text);
  }
}
