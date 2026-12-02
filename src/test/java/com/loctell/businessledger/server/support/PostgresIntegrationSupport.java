package com.loctell.businessledger.server.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

public abstract class PostgresIntegrationSupport {

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    var postgres = TestPostgresContainer.get();
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }
}