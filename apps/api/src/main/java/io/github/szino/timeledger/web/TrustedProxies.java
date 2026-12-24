package io.github.szino.timeledger.web;

import java.net.InetAddress;
import java.util.List;
import java.util.Optional;

/** A list of address ranges (CIDR) whose requests may tell us the client's address. */
final class TrustedProxies {

  private final List<Cidr> ranges;

  private TrustedProxies(List<Cidr> ranges) {
    this.ranges = ranges;
  }

  /**
   * @throws IllegalArgumentException naming the setting, when a range is not valid
   */
  static TrustedProxies parse(List<String> cidrs) {
    return new TrustedProxies(cidrs.stream().map(Cidr::parse).toList());
  }

  boolean contains(InetAddress address) {
    return ranges.stream().anyMatch(range -> range.contains(address));
  }

  /**
   * Parses an IP address literal. Never does a DNS lookup: {@link InetAddress#ofLiteral} accepts
   * only literals.
   */
  static Optional<InetAddress> parseAddress(String text) {
    String trimmed = text.strip();
    if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
      trimmed = trimmed.substring(1, trimmed.length() - 1);
    }
    try {
      return Optional.of(InetAddress.ofLiteral(trimmed));
    } catch (IllegalArgumentException _) {
      return Optional.empty();
    }
  }

  /** A class, not a record: a record would compare and print the byte array by reference. */
  private static final class Cidr {

    private final byte[] network;
    private final int prefixLength;

    private Cidr(byte[] network, int prefixLength) {
      this.network = network;
      this.prefixLength = prefixLength;
    }

    static Cidr parse(String text) {
      String[] parts = text.strip().split("/", -1);
      InetAddress address =
          parts.length == 2
              ? parseAddress(parts[0]).orElseThrow(() -> invalid(text))
              : invalidAddress(text);
      int maxLength = address.getAddress().length * 8;
      int length;
      try {
        length = Integer.parseInt(parts[1]);
      } catch (NumberFormatException _) {
        throw invalid(text);
      }
      if (length < 0 || length > maxLength) {
        throw invalid(text);
      }
      return new Cidr(address.getAddress(), length);
    }

    boolean contains(InetAddress candidate) {
      byte[] bytes = candidate.getAddress();
      if (bytes.length != network.length) {
        return false; // an IPv4 address is never inside an IPv6 range, and the other way round
      }
      int fullBytes = prefixLength / 8;
      for (int i = 0; i < fullBytes; i++) {
        if (bytes[i] != network[i]) {
          return false;
        }
      }
      int restBits = prefixLength % 8;
      if (restBits == 0) {
        return true;
      }
      int mask = (0xFF << (8 - restBits)) & 0xFF;
      return (bytes[fullBytes] & mask) == (network[fullBytes] & mask);
    }

    private static InetAddress invalidAddress(String text) {
      throw invalid(text);
    }

    private static IllegalArgumentException invalid(String text) {
      return new IllegalArgumentException(
          "TIMELEDGER_TRUSTED_PROXIES: '" + text + "' is not a valid CIDR range");
    }
  }
}
