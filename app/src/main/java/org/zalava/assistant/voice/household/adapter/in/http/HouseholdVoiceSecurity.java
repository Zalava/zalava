package org.zalava.assistant.voice.household.adapter.in.http;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class HouseholdVoiceSecurity {
  /**
   * Only the two device routes use room bearer credentials. No browser sessions or login redirects.
   */
  @Bean
  @Order(1)
  SecurityFilterChain roomSecurity(HttpSecurity http) throws Exception {
    return http.securityMatcher(HouseholdVoiceController.STATUS, HouseholdVoiceController.TURN)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(csrf -> csrf.disable())
        .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
        .build();
  }
}
