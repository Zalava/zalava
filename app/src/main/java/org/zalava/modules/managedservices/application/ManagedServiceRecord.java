package org.zalava.modules.managedservices.application;

import java.time.Instant;
import java.util.Objects;
import org.zalava.api.extensions.managed.ManagedServiceDesiredState;
import org.zalava.api.extensions.managed.ManagedServiceLifecycle;
import org.zalava.api.extensions.managed.ManagedServiceResourceGrant;

/**
 * Durable Zalava-owned reconciliation state; intent and engine observation do not overwrite each
 * other.
 */
public record ManagedServiceRecord(
    String serviceId,
    ManagedServiceDesiredState desiredState,
    String desiredRevision,
    ManagedServiceResourceGrant grant,
    String grantRevision,
    ManagedServiceObservedState observedState,
    String observedRevision,
    String ownedDataIdentity,
    int consecutiveFailures,
    Instant nextAttemptAt,
    String failureReason) {
  public ManagedServiceRecord(
      String serviceId,
      ManagedServiceDesiredState desiredState,
      String desiredRevision,
      ManagedServiceResourceGrant grant,
      String grantRevision,
      ManagedServiceObservedState observedState,
      String observedRevision,
      String ownedDataIdentity,
      int consecutiveFailures,
      Instant nextAttemptAt) {
    this(
        serviceId,
        desiredState,
        desiredRevision,
        grant,
        grantRevision,
        observedState,
        observedRevision,
        ownedDataIdentity,
        consecutiveFailures,
        nextAttemptAt,
        null);
  }

  public ManagedServiceRecord {
    Objects.requireNonNull(serviceId, "serviceId");
    if (serviceId.isBlank()) throw new IllegalArgumentException("serviceId must not be blank");
    Objects.requireNonNull(desiredState, "desiredState");
    Objects.requireNonNull(grant, "grant");
    Objects.requireNonNull(observedState, "observedState");
    Objects.requireNonNull(ownedDataIdentity, "ownedDataIdentity");
    if (desiredRevision == null
        || desiredRevision.isBlank()
        || grantRevision == null
        || grantRevision.isBlank()) {
      throw new IllegalArgumentException("desired and grant revisions must not be blank");
    }
    if (consecutiveFailures < 0)
      throw new IllegalArgumentException("consecutiveFailures must not be negative");
  }

  public ManagedServiceRecord observed(ManagedServiceObservedState state, String revision) {
    return new ManagedServiceRecord(
        serviceId,
        desiredState,
        desiredRevision,
        grant,
        grantRevision,
        state,
        revision,
        ownedDataIdentity,
        consecutiveFailures,
        nextAttemptAt,
        state == ManagedServiceObservedState.FAILED ? failureReason : null);
  }

  boolean canResumeAtStartup() {
    return desiredState.lifecycle() == ManagedServiceLifecycle.RUNNING
        && desiredRevision.equals(observedRevision);
  }

  public ManagedServiceRecord failed(Instant retryAt) {
    return failed(
        retryAt,
        "The service could not be started. Check the service and Docker settings before retrying.");
  }

  public ManagedServiceRecord readyToRetry() {
    return new ManagedServiceRecord(
        serviceId,
        desiredState,
        desiredRevision,
        grant,
        grantRevision,
        observedState,
        observedRevision,
        ownedDataIdentity,
        0,
        null,
        failureReason);
  }

  public ManagedServiceRecord failed(Instant retryAt, String reason) {
    return new ManagedServiceRecord(
        serviceId,
        desiredState,
        desiredRevision,
        grant,
        grantRevision,
        ManagedServiceObservedState.FAILED,
        observedRevision,
        ownedDataIdentity,
        consecutiveFailures + 1,
        retryAt,
        reason);
  }
}
