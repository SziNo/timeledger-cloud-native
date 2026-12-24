package io.github.szino.timeledger.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ClientIpFilterTest {

  private final ClientIpFilter filter =
      new ClientIpFilter(
          TrustedProxies.parse(List.of("10.0.0.0/8", "192.168.0.0/16", "127.0.0.0/8", "fc00::/7")));

  @Test
  void ignoresTheHeaderCompletelyWhenThePeerIsNotATrustedProxy() {
    // A client on the internet sends a made-up header directly: it is not believed.
    assertThat(filter.clientIp("203.0.113.10", List.of("198.51.100.7"))).isEqualTo("203.0.113.10");
    assertThat(filter.clientIp("203.0.113.10", List.of("10.0.0.5"))).isEqualTo("203.0.113.10");
  }

  @Test
  void usesThePeerWhenThereIsNoHeader() {
    assertThat(filter.clientIp("10.0.0.5", List.of())).isEqualTo("10.0.0.5");
  }

  @Test
  void takesTheFirstUntrustedAddressFromTheRight() {
    // client -> CloudFront (203.0.113.20, public) -> load balancer (10.0.0.9) -> app
    assertThat(filter.clientIp("10.0.0.9", List.of("198.51.100.7, 203.0.113.20")))
        .isEqualTo("203.0.113.20");
    // Only our own proxies on the right: the client is the first untrusted one.
    assertThat(filter.clientIp("10.0.0.9", List.of("198.51.100.7, 10.0.0.8")))
        .isEqualTo("198.51.100.7");
  }

  @Test
  void ignoresAddressesTheClientWroteLeftOfTheRealOne() {
    // The client sent "X-Forwarded-For: 1.2.3.4" itself; the proxy appended the real address.
    assertThat(filter.clientIp("10.0.0.9", List.of("1.2.3.4, 198.51.100.7")))
        .isEqualTo("198.51.100.7");
  }

  @Test
  void readsSeveralHeadersInOrder() {
    assertThat(filter.clientIp("10.0.0.9", List.of("198.51.100.7", "10.0.0.8")))
        .isEqualTo("198.51.100.7");
  }

  @Test
  void usesTheLeftmostWhenEveryHopIsTrusted() {
    assertThat(filter.clientIp("10.0.0.9", List.of("192.168.1.2, 10.0.0.8")))
        .isEqualTo("192.168.1.2");
  }

  @Test
  void stopsAtGarbageAndKeepsTheLastCheckedAddress() {
    assertThat(filter.clientIp("10.0.0.9", List.of("198.51.100.7, not-an-ip, 10.0.0.8")))
        .isEqualTo("10.0.0.8");
    // A host name is never looked up in DNS.
    assertThat(filter.clientIp("10.0.0.9", List.of("example.com"))).isEqualTo("10.0.0.9");
  }

  @Test
  void handlesIpv6() {
    assertThat(filter.clientIp("fd00::1", List.of("2001:db8::7")))
        .isEqualTo("2001:db8:0:0:0:0:0:7");
    assertThat(filter.clientIp("2001:db8::9", List.of("198.51.100.7"))).isEqualTo("2001:db8::9");
  }
}
