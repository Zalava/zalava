package org.zalava.modules.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BiFunction;
import org.zalava.api.FactorySecretAccess;
import org.zalava.api.ProviderFactoryContext;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaServiceContract;
import org.zalava.api.ZalavaServiceDescriptor;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.catalog.ModuleConfigurationValidator;
import org.zalava.modules.catalog.application.port.out.ModuleConfigurations;
import org.zalava.modules.catalog.install.application.port.out.EnabledModuleRegistry;
import org.zalava.modules.catalog.install.application.port.out.ModuleEnablement.EnabledModule;
import org.zalava.modules.runtime.application.DefaultRuntimeQueries;
import org.zalava.modules.runtime.application.port.out.ModuleLifecycleStore;
import org.zalava.modules.runtime.application.port.out.ModuleLifecycleStore.DesiredState;

/** Zalava-owned runtime generations separate installed descriptors from active providers. */
public final class ManagedZalavaRuntime implements ZalavaRuntime {
  public enum State {
    SETUP_REQUIRED,
    STOPPED,
    RUNNING,
    FAILED
  }

  public record ModuleState(State state, String failure) {}

  public static final class ConfigurationRequiredException extends IllegalStateException {
    public ConfigurationRequiredException() {
      super("Save the required module configuration before starting it.");
    }
  }

  private final List<ZalavaModule> loaded;
  private final Set<String> builtIns;
  private final ModuleLifecycleStore lifecycle;
  private final ModuleConfigurations configurations;
  private final ProviderFactoryContext baseContext;
  private final ModuleConfigurationValidator validator = new ModuleConfigurationValidator();
  private final Map<String, String> failures = new HashMap<>();
  private final Map<String, String> invalidConfigurations = new HashMap<>();
  private final ScheduledExecutorService retirement =
      Executors.newSingleThreadScheduledExecutor(
          Thread.ofVirtual().name("module-retirement-", 0).factory());
  private final List<Generation> retired = new ArrayList<>();
  private final Map<ZalavaModule, EnabledModule> installations;
  private boolean closed;
  private final ReentrantReadWriteLock providerLease = new ReentrantReadWriteLock(true);

  private record Generation(DefaultRuntimeQueries queries, Map<String, UUID> bindings)
      implements AutoCloseable {
    public void close() {
      queries.close();
    }
  }

  private volatile Generation current;
  private volatile Set<String> activeIds = Set.of();

  public ManagedZalavaRuntime(
      ZalavaModuleRegistry registry,
      Set<ZalavaModule> builtInModules,
      EnabledModuleRegistry enabled,
      ModuleLifecycleStore lifecycle,
      ModuleConfigurations configurations,
      ProviderFactoryContext baseContext) {
    this(registry, builtInModules, enabled, lifecycle, configurations, baseContext, Map.of());
  }

  public ManagedZalavaRuntime(
      ZalavaModuleRegistry registry,
      Set<ZalavaModule> builtInModules,
      EnabledModuleRegistry enabled,
      ModuleLifecycleStore lifecycle,
      ModuleConfigurations configurations,
      ProviderFactoryContext baseContext,
      Map<ZalavaModule, EnabledModule> installations) {
    this.installations = new IdentityHashMap<>(installations);
    this.loaded = List.copyOf(registry.modules());
    this.builtIns =
        builtInModules.stream()
            .map(module -> module.descriptor().moduleId())
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    this.lifecycle = lifecycle;
    this.configurations = configurations;
    this.baseContext = baseContext;
    lifecycle.migrateExisting(
        enabled.enabledModules().stream().map(module -> module.moduleId()).toList());
    Set<String> starting = new HashSet<>(this.builtIns);
    this.current = build(starting, null, null);
    this.activeIds = Set.copyOf(starting);
    for (ZalavaModule module : loaded) {
      String id = module.descriptor().moduleId();
      if (this.builtIns.contains(id)
          || lifecycle.desired(id).orElse(DesiredState.STOPPED) != DesiredState.RUNNING) continue;
      try {
        start(id);
      } catch (RuntimeException failure) {
        failures.put(id, safeFailure(failure));
      }
    }
  }

  public synchronized ModuleState state(String moduleId) {
    ZalavaModule module = requireLoaded(moduleId);
    if (activeIds.contains(moduleId)) return new ModuleState(State.RUNNING, "");
    if (invalidConfigurations.containsKey(moduleId)) {
      return new ModuleState(State.SETUP_REQUIRED, invalidConfigurations.get(moduleId));
    }
    String failure = failures.get(moduleId);
    if (failure != null) {
      return new ModuleState(
          configurations.active(moduleId).isEmpty() ? State.SETUP_REQUIRED : State.FAILED, failure);
    }
    if (configurations.active(moduleId).isEmpty()
        && !module.configuration().jsonSchema().isEmpty()
        && !((Map<?, ?>) module.configuration().jsonSchema().getOrDefault("properties", Map.of()))
            .isEmpty()) {
      return new ModuleState(State.SETUP_REQUIRED, "");
    }
    return new ModuleState(State.STOPPED, "");
  }

  public void start(String moduleId) {
    providerLease.writeLock().lock();
    try {
      synchronized (this) {
        startLocked(moduleId);
      }
    } finally {
      providerLease.writeLock().unlock();
    }
  }

  private void startLocked(String moduleId) {
    requireExternal(moduleId);
    if (activeIds.contains(moduleId)) return;
    ZalavaModule module = requireLoaded(moduleId);
    if (configurationRequired(module) && configurations.active(moduleId).isEmpty()) {
      ConfigurationRequiredException failure = new ConfigurationRequiredException();
      failures.put(moduleId, safeFailure(failure));
      throw failure;
    }
    Set<String> next = new HashSet<>(activeIds);
    next.add(moduleId);
    try {
      Generation candidate = build(next, null, null);
      lifecycle.set(moduleId, DesiredState.RUNNING);
      publish(candidate, next);
      failures.remove(moduleId);
      invalidConfigurations.remove(moduleId);
    } catch (RuntimeException failure) {
      failures.put(moduleId, safeFailure(failure));
      throw failure;
    }
  }

  public void stop(String moduleId) {
    providerLease.writeLock().lock();
    try {
      synchronized (this) {
        stopLocked(moduleId);
      }
    } finally {
      providerLease.writeLock().unlock();
    }
  }

  private void stopLocked(String moduleId) {
    requireExternal(moduleId);
    if (!activeIds.contains(moduleId)) {
      lifecycle.set(moduleId, DesiredState.STOPPED);
      failures.remove(moduleId);
      return;
    }
    Set<String> next = new HashSet<>(activeIds);
    next.remove(moduleId);
    Generation candidate = build(next, null, null);
    lifecycle.set(moduleId, DesiredState.STOPPED);
    publish(candidate, next);
    failures.remove(moduleId);
  }

  /** Validates a saved candidate against live factories before making it active. */
  public void applyCandidate(String moduleId) {
    providerLease.writeLock().lock();
    try {
      synchronized (this) {
        applyCandidateLocked(moduleId);
      }
    } finally {
      providerLease.writeLock().unlock();
    }
  }

  private void applyCandidateLocked(String moduleId) {
    requireLoaded(moduleId);
    ModuleConfigurationSnapshot candidateConfiguration =
        configurations
            .candidate(moduleId)
            .orElseThrow(
                () -> new IllegalArgumentException("No candidate configuration for " + moduleId));
    validateConfiguration(requireLoaded(moduleId), candidateConfiguration);
    Generation candidate = null;
    try {
      if (activeIds.contains(moduleId)) {
        candidate =
            build(
                activeIds,
                candidateConfiguration,
                freezeSecrets(candidateConfiguration, configurations.candidateSecrets(moduleId)));
      }
      configurations.promoteCandidate(moduleId);
      if (candidate != null) publish(candidate, activeIds);
      failures.remove(moduleId);
      invalidConfigurations.remove(moduleId);
    } catch (RuntimeException failure) {
      if (candidate != null) candidate.close();
      failures.put(moduleId, safeFailure(failure));
      throw failure;
    }
  }

  private Generation build(
      Set<String> active,
      ModuleConfigurationSnapshot override,
      FactorySecretAccess overrideSecrets) {
    List<ZalavaModule> modules =
        loaded.stream().filter(module -> active.contains(module.descriptor().moduleId())).toList();
    for (ZalavaModule module : modules) {
      ModuleConfigurationSnapshot snapshot =
          override != null && override.moduleId().equals(module.descriptor().moduleId())
              ? override
              : configurations.active(module.descriptor().moduleId()).orElse(null);
      if (snapshot != null) {
        try {
          validateConfiguration(module, snapshot);
          invalidConfigurations.remove(module.descriptor().moduleId());
        } catch (IllegalArgumentException invalid) {
          String location =
              invalid
                      instanceof
                      ModuleConfigurationValidator.InvalidConfigurationException violation
                  ? violation.location()
                  : "";
          String message = "Review the saved settings for this module version.";
          if (!location.isBlank() && !location.equals("$")) {
            message += " Check settings at " + location + ".";
          }
          invalidConfigurations.put(module.descriptor().moduleId(), message);
          throw invalid;
        }
      }
    }
    Map<String, Object> modulesConfiguration = new HashMap<>();
    Object existing = baseContext.configuration().get("modules");
    if (existing instanceof Map<?, ?> original) {
      original.forEach((key, value) -> modulesConfiguration.put(String.valueOf(key), value));
    }
    Map<String, FactorySecretAccess> secrets = new HashMap<>(baseContext.moduleSecrets());
    var snapshots = new HashMap<>(configurations.activeConfigurations());
    snapshots.forEach(
        (id, snapshot) -> {
          modulesConfiguration.put(id, Map.of("factories", snapshot.factories()));
          secrets.put(id, freezeSecrets(snapshot, configurations.secrets(id)));
        });
    if (override != null) {
      snapshots.put(override.moduleId(), override);
      modulesConfiguration.put(override.moduleId(), Map.of("factories", override.factories()));
      secrets.put(override.moduleId(), overrideSecrets);
    }
    ProviderFactoryContext context =
        new ProviderFactoryContext(
            Map.of("modules", Map.copyOf(modulesConfiguration)),
            baseContext.secrets(),
            Map.copyOf(secrets),
            baseContext.moduleServices());
    var queries = new DefaultRuntimeQueries(new StaticZalavaModuleRegistry(modules), context);
    Map<String, UUID> bindings = new HashMap<>();
    for (var module : modules) {
      var installed = installations.get(module);
      if (installed == null) continue;
      String id = installed.moduleId();
      if (!id.equals(module.descriptor().moduleId())
          || !installed.version().equals(module.descriptor().version())) continue;
      if (!snapshots.containsKey(id)
          && (modulesConfiguration.containsKey(id) || secrets.containsKey(id))) continue;
      ProviderBinding.compute(installed, snapshots.get(id), secrets.get(id))
          .ifPresent(pin -> bindings.put(id, pin));
    }
    return new Generation(queries, Map.copyOf(bindings));
  }

  private void publish(Generation candidate, Set<String> next) {
    Generation previous = current;
    current = candidate;
    activeIds = Set.copyOf(next);
    retired.add(previous);
    retirement.schedule(
        () -> {
          synchronized (ManagedZalavaRuntime.this) {
            if (retired.remove(previous)) previous.close();
          }
        },
        60,
        TimeUnit.SECONDS);
  }

  private ZalavaModule requireLoaded(String moduleId) {
    return loaded.stream()
        .filter(module -> module.descriptor().moduleId().equals(moduleId))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Module is not loaded: " + moduleId));
  }

  private static FactorySecretAccess freezeSecrets(
      ModuleConfigurationSnapshot snapshot, FactorySecretAccess source) {
    Map<String, char[]> values = new HashMap<>();
    snapshot
        .secretReferences()
        .values()
        .forEach(
            reference ->
                source.resolve(reference).ifPresent(value -> values.put(reference, value.clone())));
    return reference -> Optional.ofNullable(values.get(reference)).map(char[]::clone);
  }

  private void validateConfiguration(ZalavaModule module, ModuleConfigurationSnapshot snapshot) {
    if (!module.descriptor().moduleId().equals(snapshot.moduleId())) {
      throw new IllegalArgumentException("Configuration does not match the loaded module");
    }
    validator.validateDocument(module.configuration(), snapshot.factories());
  }

  private static boolean configurationRequired(ZalavaModule module) {
    Object properties = module.configuration().jsonSchema().get("properties");
    return properties instanceof Map<?, ?> map && !map.isEmpty();
  }

  private void requireExternal(String moduleId) {
    requireLoaded(moduleId);
    if (builtIns.contains(moduleId))
      throw new IllegalArgumentException("Bundled module cannot be stopped: " + moduleId);
  }

  private static String safeFailure(RuntimeException failure) {
    return failure.getClass().getSimpleName() + ": " + String.valueOf(failure.getMessage());
  }

  @Override
  public List<ZalavaModule> modules() {
    return loaded;
  }

  @Override
  public List<ZalavaModule> activeModules() {
    Set<String> active = activeIds;
    return loaded.stream()
        .filter(module -> active.contains(module.descriptor().moduleId()))
        .toList();
  }

  @Override
  public List<LoadedZalavaProvider> loadedProviders() {
    return current.queries().loadedProviders();
  }

  @Override
  public List<ZalavaServiceDescriptor> loadedServiceDescriptors() {
    return current.queries().loadedServiceDescriptors();
  }

  @Override
  public <T>
      Optional<org.zalava.modules.runtime.application.port.in.RuntimeQueries.LoadedZalavaService<T>>
          findService(ZalavaServiceContract<T> contract) {
    return current.queries().findService(contract);
  }

  @Override
  public <T> Optional<T> withBoundProvider(
      String id, BiFunction<UUID, ZalavaProvider, T> operation) {
    providerLease.readLock().lock();
    try {
      if (closed) return Optional.empty();
      var matches =
          current.queries().loadedProviders().stream()
              .filter(p -> p.provider().descriptor().providerId().equals(id))
              .toList();
      if (matches.size() != 1) return Optional.empty();
      var loadedProvider = matches.getFirst();
      var provider = loadedProvider.provider();
      String owner = loadedProvider.module().moduleId();
      var binding = current.bindings().get(owner);
      if (binding == null || !owner.equals(provider.descriptor().moduleId()))
        return Optional.empty();
      return Optional.of(operation.apply(binding, provider));
    } finally {
      providerLease.readLock().unlock();
    }
  }

  @Override
  public void close() {
    providerLease.writeLock().lock();
    try {
      synchronized (this) {
        closed = true;
        retirement.shutdownNow();
        current.close();
        retired.forEach(Generation::close);
        retired.clear();
      }
    } finally {
      providerLease.writeLock().unlock();
    }
  }
}
