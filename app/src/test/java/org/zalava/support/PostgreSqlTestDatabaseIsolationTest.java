package org.zalava.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.sql.DriverManager;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class PostgreSqlTestDatabaseIsolationTest {
  @Test
  void isolatedUrlsDoNotSharePersistentDatabaseState() throws Exception {
    String firstUrl = PostgreSqlTestDatabase.isolatedJdbcUrl();
    String secondUrl = PostgreSqlTestDatabase.isolatedJdbcUrl();
    try (var first = DriverManager.getConnection(firstUrl, "test", "test");
        var second = DriverManager.getConnection(secondUrl, "test", "test");
        var firstStatement = first.createStatement();
        var secondStatement = second.createStatement()) {
      firstStatement.execute("CREATE TABLE isolated_test_marker (id integer)");
      try (var result =
          secondStatement.executeQuery("SELECT to_regclass('public.isolated_test_marker')")) {
        assertThat(result.next()).isTrue();
        assertThat(result.getString(1)).isNull();
      }
    }
  }

  @Test
  void testApplicationPropertiesUsesCentralizedPostgreSqlImageTag() throws Exception {
    Properties properties = new Properties();
    try (InputStream stream =
        getClass().getClassLoader().getResourceAsStream("application.properties")) {
      assertThat(stream).isNotNull();
      properties.load(stream);
    }
    assertThat(properties.getProperty("spring.datasource.url"))
        .isEqualTo(PostgreSqlTestDatabase.jdbcUrl());
  }
}
