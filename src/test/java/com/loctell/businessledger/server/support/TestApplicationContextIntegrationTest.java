package com.loctell.businessledger.server.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class TestApplicationContextIntegrationTest extends PostgresIntegrationSupport {

  @Test
  void contextStartsWithTestProfileConfiguration() {}
}