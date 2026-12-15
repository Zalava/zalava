package org.zalava.modules.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ProviderFactoryContext;
import org.zalava.api.ProviderFactoryDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaServiceContract;
import org.zalava.api.ZalavaServiceDescriptor;
import org.zalava.api.ZalavaServiceFactory;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.modules.catalog.FileSystemModuleConfigurationStore;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.catalog.install.application.port.out.ModuleEnablement.EnabledModule;
import org.zalava.modules.runtime.adapter.out.filesystem.FileSystemModuleLifecycleStore;
import org.zalava.modules.runtime.application.port.out.ModuleLifecycleStore.DesiredState;

class ManagedZalavaRuntimeTest {
  private static final AtomicInteger SERVICE_FACTORY_CREATIONS = new AtomicInteger();
  @TempDir Path directory;

  @Test
  void bindingSurvivesRestartButChangesWithArtifactsOrConfiguration() {
    var lifecycle = new FileSystemModuleLifecycleStore(directory);
    var configurations = new FileSystemModuleConfigurationStore(directory);
    configurations.saveCandidate(snapshot("ready"), Map.of());
    configurations.promoteCandidate("fixture");
    lifecycle.set("fixture", DesiredState.RUNNING);
    UUID original;
    try (var runtime = boundRuntime(lifecycle, configurations, "a")) {
      original = runtime.withBoundProvider("provider", (pin, p) -> pin).orElseThrow();
    }
    try (var runtime = boundRuntime(lifecycle, configurations, "b")) {
      assertThat(runtime.withBoundProvider("provider", (pin, p) -> pin).orElseThrow())
          .isNotEqualTo(original);
    }
    try (var runtime = boundRuntime(lifecycle, configurations, "a")) {
      assertThat(runtime.withBoundProvider("provider", (pin, p) -> pin)).contains(original);
      configurations.saveCandidate(snapshot("changed"), Map.of());
      runtime.applyCandidate("fixture");
      assertThat(runtime.withBoundProvider("provider", (pin, p) -> pin).orElseThrow())
          .isNotEqualTo(original);
    }
    try (var runtime = runtime(lifecycle, configurations)) {
      assertThat(runtime.withBoundProvider("provider", (pin, p) -> pin)).isEmpty();
    }
  }

  @Test
  void stopWaitsForBoundOperationAndPreventsSubsequentCalls() throws Exception {
    var lifecycle = new FileSystemModuleLifecycleStore(directory);
    var configurations = new FileSystemModuleConfigurationStore(directory);
    configurations.saveCandidate(snapshot("ready"), Map.of());
    configurations.promoteCandidate("fixture");
    lifecycle.set("fixture", DesiredState.RUNNING);
    try (var runtime = boundRuntime(lifecycle, configurations, "a");
        var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var entered = new CountDownLatch(1);
      var release = new CountDownLatch(1);
      var stopping = new CountDownLatch(1);
      var invocation =
          pool.submit(
              () ->
                  runtime.withBoundProvider(
                      "provider",
                      (pin, p) -> {
                        entered.countDown();
                        try {
                          return release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                          throw new AssertionError(e);
                        }
                      }));
      assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
      var concurrent = pool.submit(() -> runtime.withBoundProvider("provider", (pin, p) -> true));
      assertThat(concurrent.get(5, TimeUnit.SECONDS)).contains(true);
      var stop =
          pool.submit(
              () -> {
                stopping.countDown();
                runtime.stop("fixture");
              });
      try {
        assertThat(stopping.await(5, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> stop.get(200, TimeUnit.MILLISECONDS))
            .isInstanceOf(TimeoutException.class);
      } finally {
        release.countDown();
      }
      assertThat(invocation.get(5, TimeUnit.SECONDS)).contains(true);
      stop.get(5, TimeUnit.SECONDS);
      assertThat(runtime.withBoundProvider("provider", (pin, p) -> pin)).isEmpty();
    }
  }

  @Test
  void lifecycleWaiterDoesNotPreventBoundCallFromReadingState() throws Exception {
    var lifecycle = new FileSystemModuleLifecycleStore(directory);
    var configurations = new FileSystemModuleConfigurationStore(directory);
    configurations.saveCandidate(snapshot("ready"), Map.of());
    configurations.promoteCandidate("fixture");
    lifecycle.set("fixture", DesiredState.RUNNING);
    try (var runtime = boundRuntime(lifecycle, configurations, "a");
        var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var entered = new CountDownLatch(1);
      var inspect = new CountDownLatch(1);
      var invocation =
          pool.submit(
              () ->
                  runtime.withBoundProvider(
                      "provider",
                      (pin, provider) -> {
                        entered.countDown();
                        try {
                          if (!inspect.await(5, TimeUnit.SECONDS))
                            throw new IllegalStateException("timed out");
                        } catch (InterruptedException interrupted) {
                          Thread.currentThread().interrupt();
                          throw new IllegalStateException(interrupted);
                        }
                        return runtime.state("fixture").state();
                      }));
      assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
      var stop = pool.submit(() -> runtime.stop("fixture"));
      try {
        assertThatThrownBy(() -> stop.get(200, TimeUnit.MILLISECONDS))
            .isInstanceOf(TimeoutException.class);
      } finally {
        inspect.countDown();
      }
      assertThat(invocation.get(5, TimeUnit.SECONDS)).contains(ManagedZalavaRuntime.State.RUNNING);
      stop.get(5, TimeUnit.SECONDS);
    }
  }

  private ManagedZalavaRuntime boundRuntime(
      FileSystemModuleLifecycleStore lifecycle,
      FileSystemModuleConfigurationStore configurations,
      String digest) {
    var module = new FixtureModule();
    var installed =
        new EnabledModule(
            "fixture", "1.0.0", "fixture.jar", "sha256:" + digest.repeat(64), "1.0.0");
    return new ManagedZalavaRuntime(
        new StaticZalavaModuleRegistry(List.of(module)),
        Set.of(),
        () -> List.of(installed),
        lifecycle,
        configurations,
        ProviderFactoryContext.empty(),
        Map.of(module, installed));
  }

  @Test
  void missingConfigurationDoesNotBlockBootAndCanBeAppliedThenStartedLive() {
    FileSystemModuleLifecycleStore lifecycle = new FileSystemModuleLifecycleStore(directory);
    FileSystemModuleConfigurationStore configurations =
        new FileSystemModuleConfigurationStore(directory);
    lifecycle.set("fixture", DesiredState.RUNNING);

    try (ManagedZalavaRuntime runtime = runtime(lifecycle, configurations)) {
      assertThat(runtime.modules()).hasSize(1);
      assertThat(runtime.activeModules()).isEmpty();
      assertThat(runtime.state("fixture").state())
          .isEqualTo(ManagedZalavaRuntime.State.SETUP_REQUIRED);

      assertThatThrownBy(() -> runtime.start("fixture"))
          .isInstanceOf(ManagedZalavaRuntime.ConfigurationRequiredException.class)
          .hasMessage("Save the required module configuration before starting it.");
      configurations.saveCandidate(snapshot("ready"), Map.of());
      runtime.applyCandidate("fixture");
      runtime.start("fixture");
      assertThat(runtime.activeModules()).hasSize(1);
      assertThat(runtime.state("fixture").state()).isEqualTo(ManagedZalavaRuntime.State.RUNNING);

      configurations.saveCandidate(snapshot("broken"), Map.of());
      assertThatThrownBy(() -> runtime.applyCandidate("fixture"))
          .isInstanceOf(IllegalStateException.class);
      assertThat(configurations.active("fixture").orElseThrow().factories())
          .isEqualTo(snapshot("ready").factories());
      assertThat(runtime.activeModules()).hasSize(1);

      runtime.stop("fixture");
      assertThat(runtime.activeModules()).isEmpty();
      assertThat(runtime.state("fixture").state()).isEqualTo(ManagedZalavaRuntime.State.STOPPED);
    }
  }

  @Test
  void anEnabledServiceModuleWithoutConfigurationDoesNotBlockZalavaStartup() {
    SERVICE_FACTORY_CREATIONS.set(0);
    FileSystemModuleLifecycleStore lifecycle = new FileSystemModuleLifecycleStore(directory);
    lifecycle.set("service-fixture", DesiredState.RUNNING);

    ManagedZalavaRuntime runtime =
        new ManagedZalavaRuntime(
            new StaticZalavaModuleRegistry(List.of(new ServiceFixtureModule())),
            Set.of(),
            List::of,
            lifecycle,
            new FileSystemModuleConfigurationStore(directory),
            ProviderFactoryContext.empty());

    assertThat(runtime.state("service-fixture").state())
        .isEqualTo(ManagedZalavaRuntime.State.SETUP_REQUIRED);
    assertThat(runtime.loadedProviders()).isEmpty();
    assertThat(SERVICE_FACTORY_CREATIONS).hasValue(0);
  }

  @Test
  void upgradedModuleUsesCompatibleSavedConfiguration() {
    var lifecycle = new FileSystemModuleLifecycleStore(directory);
    var configurations = new FileSystemModuleConfigurationStore(directory);
    var old = snapshot("ready");
    configurations.saveCandidate(
        new ModuleConfigurationSnapshot(
            old.moduleId(), "0.9.0", old.schemaId(), old.factories(), old.secretReferences()),
        Map.of());
    configurations.promoteCandidate("fixture");
    lifecycle.set("fixture", DesiredState.RUNNING);

    try (var runtime = runtime(lifecycle, configurations)) {
      assertThat(runtime.state("fixture").state()).isEqualTo(ManagedZalavaRuntime.State.RUNNING);
      assertThat(configurations.active("fixture").orElseThrow().version()).isEqualTo("0.9.0");
    }
  }

  @Test
  void upgradedModuleRequestsSetupWhenSavedConfigurationViolatesSchema() {
    var lifecycle = new FileSystemModuleLifecycleStore(directory);
    var configurations = new FileSystemModuleConfigurationStore(directory);
    configurations.saveCandidate(
        new ModuleConfigurationSnapshot(
            "fixture", "0.9.0", "old", Map.of("fixture-factory", "invalid"), Map.of()),
        Map.of());
    configurations.promoteCandidate("fixture");
    lifecycle.set("fixture", DesiredState.RUNNING);

    try (var runtime = runtime(lifecycle, configurations)) {
      assertThat(runtime.state("fixture").state())
          .isEqualTo(ManagedZalavaRuntime.State.SETUP_REQUIRED);
      assertThat(configurations.active("fixture").orElseThrow().factories())
          .containsEntry("fixture-factory", "invalid");
      configurations.saveCandidate(snapshot("ready"), Map.of());
      runtime.applyCandidate("fixture");
      runtime.start("fixture");
      assertThat(runtime.state("fixture").state()).isEqualTo(ManagedZalavaRuntime.State.RUNNING);
    }
  }

  private ManagedZalavaRuntime runtime(
      FileSystemModuleLifecycleStore lifecycle, FileSystemModuleConfigurationStore configurations) {
    return new ManagedZalavaRuntime(
        new StaticZalavaModuleRegistry(List.of(new FixtureModule())),
        Set.of(),
        List::of,
        lifecycle,
        configurations,
        ProviderFactoryContext.empty());
  }

  private static ModuleConfigurationSnapshot snapshot(String endpoint) {
    return new ModuleConfigurationSnapshot(
        "fixture",
        "1.0.0",
        "fixture-schema",
        Map.of("fixture-factory", Map.of("endpoint", endpoint)),
        Map.of());
  }

  private static final class FixtureModule implements ZalavaModule {
    @Override
    public ModuleDescriptor descriptor() {
      return new ModuleDescriptor("fixture", "1.0.0", "Fixture", "Fixture module");
    }

    @Override
    public ModuleConfigurationDescriptor configuration() {
      return new ModuleConfigurationDescriptor(
          Map.of(
              "type",
              "object",
              "properties",
              Map.of(
                  "fixture-factory",
                  Map.of(
                      "type",
                      "object",
                      "properties",
                      Map.of("endpoint", Map.of("type", "string"))))));
    }

    @Override
    public List<ProviderFactory> providerFactories() {
      return List.of(
          new ProviderFactory() {
            @Override
            public ProviderFactoryDescriptor descriptor() {
              return new ProviderFactoryDescriptor(
                  "fixture-factory", "fixture", "fixture", "Fixture", "Fixture");
            }

            @Override
            public List<ZalavaProvider> createProviders(ProviderFactoryContext context) {
              Object endpoint = context.configuration().get("endpoint");
              if (endpoint == null || endpoint.equals("broken")) {
                throw new IllegalStateException("Fixture requires a working endpoint");
              }
              return List.of(
                  new ZalavaProvider() {
                    public ProviderDescriptor descriptor() {
                      return new ProviderDescriptor(
                          "provider",
                          "fixture",
                          "fixture",
                          "Fixture",
                          "Fixture",
                          "1.0.0",
                          capabilities(),
                          List.of(),
                          Map.of());
                    }

                    public ProviderCapabilities capabilities() {
                      return ProviderCapabilities.toolsOnly();
                    }

                    public List<ZalavaToolDescriptor> listTools() {
                      return List.of();
                    }
                  });
            }
          });
    }
  }

  private static final class ServiceFixtureModule implements ZalavaModule {
    private static final ZalavaServiceContract<AutoCloseable> CONTRACT =
        new ZalavaServiceContract<>("fixture-service", "1", AutoCloseable.class);

    @Override
    public ModuleDescriptor descriptor() {
      return new ModuleDescriptor("service-fixture", "1.0.0", "Service fixture", "Service fixture");
    }

    @Override
    public ModuleConfigurationDescriptor configuration() {
      return new ModuleConfigurationDescriptor(
          Map.of(
              "type",
              "object",
              "properties",
              Map.of(
                  "services",
                  Map.of(
                      "type",
                      "object",
                      "required",
                      List.of("endpoint"),
                      "properties",
                      Map.of("endpoint", Map.of("type", "string", "minLength", 1))))));
    }

    @Override
    public List<ProviderFactory> providerFactories() {
      return List.of();
    }

    @Override
    public List<ZalavaServiceFactory<?>> serviceFactories() {
      return List.of(
          new ZalavaServiceFactory<AutoCloseable>() {
            @Override
            public ZalavaServiceDescriptor descriptor() {
              return new ZalavaServiceDescriptor("fixture-service", "service-fixture", "1");
            }

            @Override
            public ZalavaServiceContract<AutoCloseable> contract() {
              return CONTRACT;
            }

            @Override
            public AutoCloseable create(org.zalava.api.ZalavaServiceFactoryContext context) {
              SERVICE_FACTORY_CREATIONS.incrementAndGet();
              throw new IllegalStateException("service endpoint is required");
            }
          });
    }
  }
}
