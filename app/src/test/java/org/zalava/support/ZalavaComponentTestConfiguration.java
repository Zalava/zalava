package org.zalava.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class ZalavaComponentTestConfiguration {

  @Bean
  @Primary
  DelegatingTestChatModel deterministicChatModel() {
    return new DelegatingTestChatModel();
  }
}
