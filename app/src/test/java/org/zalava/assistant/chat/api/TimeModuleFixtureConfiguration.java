package org.zalava.assistant.chat.api;

import java.util.List;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.zalava.api.InvocationContext;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ProviderFactoryContext;
import org.zalava.api.ProviderFactoryDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaOperationResult;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;

@TestConfiguration(proxyBeanMethods = false)
public class TimeModuleFixtureConfiguration {

  @Bean
  ZalavaModule timeModule() {
    ZalavaProvider provider =
        new ZalavaProvider() {
          @Override
          public ProviderDescriptor descriptor() {
            return new ProviderDescriptor(
                "time-provider",
                "test-time",
                "time",
                "Test Time",
                "Current time provider",
                "1.0.0",
                ProviderCapabilities.toolsOnly(),
                List.of(),
                Map.of());
          }

          @Override
          public ProviderCapabilities capabilities() {
            return ProviderCapabilities.toolsOnly();
          }

          @Override
          public List<ZalavaToolDescriptor> listTools() {
            return List.of(
                new ZalavaToolDescriptor(
                    "current_time",
                    "Returns the current time.",
                    false,
                    List.of(),
                    Map.of("type", "object")));
          }

          @Override
          public ZalavaOperationResult callTool(
              String toolName, Map<String, Object> argumentValues, InvocationContext context) {
            return ZalavaOperationResult.success(Map.of("time", "12:34:56Z"));
          }
        };
    return new ZalavaModule() {
      @Override
      public ModuleDescriptor descriptor() {
        return new ModuleDescriptor("test-time", "1.0.0", "Test Time", "Test time module");
      }

      @Override
      public List<ProviderFactory> providerFactories() {
        return List.of(
            new ProviderFactory() {
              @Override
              public ProviderFactoryDescriptor descriptor() {
                return new ProviderFactoryDescriptor(
                    "time-factory", "test-time", "time", "Test Time", "Test time provider");
              }

              @Override
              public List<ZalavaProvider> createProviders(ProviderFactoryContext context) {
                return List.of(provider);
              }
            });
      }
    };
  }
}
