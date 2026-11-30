package org.zalava.modules.managedservices.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.zalava.api.ZalavaServiceFactoryContext;
import org.zalava.modules.managedservices.application.port.out.ManagedServiceStateStore;

/** Restores existing resources to the approved running state on host startup. */
public final class ManagedServiceStartup {
  private final ManagedServiceStateStore states;
  private final ManagedServiceReconciler reconciler;

  public ManagedServiceStartup(
      ManagedServiceStateStore states, ManagedServiceReconciler reconciler) {
    this.states = states;
    this.reconciler = reconciler;
  }

  public List<String> restore(Set<String> activeModules) {
    var failed = new ArrayList<String>();
    for (var recorded : states.findAll()) {
      try {
        var current = states.find(recorded.serviceId()).orElse(null);
        if (current == null
            || !current.canResumeAtStartup()
            || !activeModules.contains(current.grant().moduleId())) continue;
        var authority =
            new ZalavaServiceFactoryContext(current.grant().moduleId(), Map.of(), Map.of())
                .managedServiceAuthority();
        var recovered = reconciler.resumeExisting(authority, current);
        if (recovered.observedState() == ManagedServiceObservedState.FAILED) {
          failed.add(current.serviceId());
        }
      } catch (RuntimeException failure) {
        failed.add(recorded.serviceId());
      }
    }
    return List.copyOf(failed);
  }
}
