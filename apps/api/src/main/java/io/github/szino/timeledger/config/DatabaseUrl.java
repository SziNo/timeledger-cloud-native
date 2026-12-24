package io.github.szino.timeledger.config;

/** The JDBC URL of the database, shared by the API and the operator commands. */
public final class DatabaseUrl {

  private DatabaseUrl() {}

  /** The JDBC URL, without the user and the password. */
  public static String of(String host, int port, String name, String sslmode, String sslrootcert) {
    StringBuilder url =
        new StringBuilder("jdbc:postgresql://")
            .append(host)
            .append(':')
            .append(port)
            .append('/')
            .append(name)
            .append("?sslmode=")
            .append(sslmode);
    if (!sslrootcert.isBlank()) {
      url.append("&sslrootcert=").append(sslrootcert);
    }
    return url.toString();
  }
}
