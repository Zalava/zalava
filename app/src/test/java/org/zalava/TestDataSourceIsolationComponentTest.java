package org.zalava;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.zalava.support.ZalavaComponentTest;

@ZalavaComponentTest
class TestDataSourceIsolationComponentTest {

  @Autowired private DataSource dataSource;

  @Test
  void usesTheSharedPostgreSqlComponentDatasource() {
    assertThat(dataSource).isInstanceOf(LazyConnectionDataSourceProxy.class);

    DataSource targetDataSource =
        ((LazyConnectionDataSourceProxy) dataSource).getTargetDataSource();
    assertThat(targetDataSource).isInstanceOf(HikariDataSource.class);

    HikariDataSource hikariDataSource = (HikariDataSource) targetDataSource;
    assertThat(hikariDataSource.getJdbcUrl()).startsWith("jdbc:tc:postgresql:");
  }
}
