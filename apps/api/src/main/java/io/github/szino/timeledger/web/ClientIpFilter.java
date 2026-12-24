package io.github.szino.timeledger.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Finds the client's address. {@code X-Forwarded-For} is believed only when the request comes from
 * a trusted proxy (a private address range by default): anybody can send the header.
 *
 * <p>The list is read from the right. Each proxy appends the address it got the request from, so
 * the rightmost entries were written by our own proxies; the first entry from the right that is not
 * a trusted proxy is the client. Entries left of it could be made up by the client.
 */
public class ClientIpFilter extends OncePerRequestFilter {

  static final String HEADER = "X-Forwarded-For";

  private final TrustedProxies trustedProxies;

  public ClientIpFilter(TrustedProxies trustedProxies) {
    this.trustedProxies = trustedProxies;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String clientIp =
        clientIp(request.getRemoteAddr(), Collections.list(request.getHeaders(HEADER)));
    chain.doFilter(new ClientIpRequest(request, clientIp), response);
  }

  /**
   * @param peer the address of the direct connection
   * @param headerValues every {@code X-Forwarded-For} header, in order
   */
  String clientIp(String peer, List<String> headerValues) {
    Optional<InetAddress> peerAddress = TrustedProxies.parseAddress(peer);
    if (peerAddress.isEmpty() || !trustedProxies.contains(peerAddress.get())) {
      // The direct peer is not our proxy: its X-Forwarded-For is not worth anything.
      return peer;
    }
    List<String> hops = new ArrayList<>();
    for (String value : headerValues) {
      for (String part : value.split(",", -1)) {
        hops.add(part.strip());
      }
    }
    String client = peer;
    for (String hop : hops.reversed()) {
      Optional<InetAddress> address = TrustedProxies.parseAddress(hop);
      if (address.isEmpty()) {
        // Garbage in the chain: stop at the last address we could check.
        return client;
      }
      client = address.get().getHostAddress();
      if (!trustedProxies.contains(address.get())) {
        return client;
      }
    }
    return client;
  }

  private static final class ClientIpRequest extends HttpServletRequestWrapper {

    private final String clientIp;

    ClientIpRequest(HttpServletRequest request, String clientIp) {
      super(request);
      this.clientIp = clientIp;
    }

    @Override
    public String getRemoteAddr() {
      return clientIp;
    }

    @Override
    public String getRemoteHost() {
      return clientIp;
    }
  }
}
