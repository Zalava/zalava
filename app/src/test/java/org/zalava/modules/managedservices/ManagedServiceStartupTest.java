package org.zalava.modules.managedservices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaServiceContract;
import org.zalava.api.ZalavaServiceDescriptor;
import org.zalava.api.ZalavaServiceFactory;
import org.zalava.api.ZalavaServiceFactoryContext;
import org.zalava.api.extensions.managed.ManagedServiceDesiredState;
import org.zalava.api.extensions.managed.ManagedServiceEngine;
import org.zalava.api.extensions.managed.ManagedServiceLifecycle;
import org.zalava.api.extensions.managed.ManagedServiceLimits;
import org.zalava.api.extensions.managed.ManagedServiceResourceGrant;
import org.zalava.modules.managedservices.adapter.out.filesystem.FileSystemManagedServiceStateStore;
import org.zalava.modules.managedservices.application.ManagedServiceObservedState;
import org.zalava.modules.managedservices.application.ManagedServiceRecord;
import org.zalava.support.RestartableZalavaApplicationContext;

@Isolated("Restarts the host and its process-wide logging configuration")
class ManagedServiceStartupTest {
  private static final String MODULE = "managed-startup-fixture";
  private static final String SERVICE = "startup-fixture-service";
  private static final String DATA = "startup-fixture-data";

  @Test
  void hostStartupStartsTheExistingServiceThroughTheResolvedEngine(@TempDir Path workspace)
      throws Exception {
    var states = new FileSystemManagedServiceStateStore(workspace);
    var limits = new ManagedServiceLimits(1000, 10, 1);
    var readiness = Duration.ofSeconds(1);
    var desired =
        new ManagedServiceDesiredState(
            SERVICE,
            "registry.example/fixture@sha256:" + "a".repeat(64),
            "1",
            ManagedServiceLifecycle.RUNNING,
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of(),
            limits,
            readiness,
            3);
    var grant =
        new ManagedServiceResourceGrant(
            MODULE, Set.of(), Set.of(), Set.of(), Set.of(), limits, readiness, 3);
    states.save(
        new ManagedServiceRecord(
            SERVICE,
            desired,
            "revision",
            grant,
            "grant",
            ManagedServiceObservedState.RUNNING,
            "revision",
            DATA,
            0,
            null));

    try (var host =
        RestartableZalavaApplicationContext.start(
            workspace, Map.of("spring.ai.model.chat", "unknown"), Fixture.class)) {
      var engine = host.getBean(ManagedServiceEngine.class);
      verify(engine).start(SERVICE);
      assertThat(engine.inspect(SERVICE).ready()).isTrue();
      assertThat(states.find(SERVICE))
          .hasValueSatisfying(record -> assertThat(record.ownedDataIdentity()).isEqualTo(DATA));
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Fixture {
    @Bean
    ManagedServiceEngine startupFixtureEngine() {
      var engine = mock(ManagedServiceEngine.class);
      var running = new AtomicBoolean();
      when(engine.inspect(SERVICE))
          .thenAnswer(
              ignored ->
                  new ManagedServiceEngine.Observation(
                      true, running.get(), running.get(), MODULE, DATA));
      doAnswer(
              ignored -> {
                running.set(true);
                return null;
              })
          .when(engine)
          .start(SERVICE);
      return engine;
    }

    @Bean
    ZalavaModule startupFixtureModule(ManagedServiceEngine engine) {
      return new ZalavaModule() {
        @Override
        public ModuleDescriptor descriptor() {
          return new ModuleDescriptor(MODULE, "1.0.0", "Managed startup fixture", "Test fixture");
        }

        @Override
        public List<ProviderFactory> providerFactories() {
          return List.of();
        }

        @Override
        public List<ZalavaServiceFactory<?>> serviceFactories() {
          return List.of(
              new ZalavaServiceFactory<ManagedServiceEngine>() {
                @Override
                public ZalavaServiceDescriptor descriptor() {
                  return new ZalavaServiceDescriptor(
                      contract().serviceId(), MODULE, contract().contractVersion());
                }

                @Override
                public ZalavaServiceContract<ManagedServiceEngine> contract() {
                  return ManagedServiceEngine.CONTRACT;
                }

                @Override
                public ManagedServiceEngine create(ZalavaServiceFactoryContext context) {
                  return engine;
                }
              });
        }
      };
    }
  }
}
