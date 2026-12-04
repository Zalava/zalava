package org.zalava.support;

import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Single source of truth for Testcontainers PostgreSQL image version, container creation, and JDBC
 * URLs across Zalava tests.
 */
public final class PostgreSqlTestDatabase {

  public static final String IMAGE_TAG = "19.0-alpine";
  public static final String IMAGE = "postgres:" + IMAGE_TAG;

  private static final String JDBC_URL =
      "jdbc:tc:postgresql:" + IMAGE_TAG + ":///zalava_test?TC_DAEMON=true";

  private PostgreSqlTestDatabase() {}

  public static DockerImageName imageName() {
    return DockerImageName.parse(IMAGE);
  }

  public static PostgreSQLContainer newContainer() {
    return new PostgreSQLContainer(imageName());
  }

  public static void register(DynamicPropertyRegistry registry) {
    String jdbcUrl = newJdbcUrl();
    registry.add("spring.datasource.url", () -> jdbcUrl);
  }

  public static String jdbcUrl() {
    return JDBC_URL;
  }

  public static String newJdbcUrl() {
    return JDBC_URL;
  }

  public static String isolatedJdbcUrl() {
    return isolatedJdbcUrl("zalava");
  }

  public static String isolatedJdbcUrl(String prefix) {
    return "jdbc:tc:postgresql:"
        + IMAGE_TAG
        + ":///"
        + prefix
        + "_"
        + UUID.randomUUID().toString().replace("-", "")
        + "?TC_DAEMON=true";
  }
}
