package org.zalava.web.surface;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.zalava.identity.accounts.domain.Actor;

/**
 * Bounded, actor-scoped, resource-scoped, single-use server-side action token registry for trusted
 * A2UI surfaces.
 */
@Component
public final class TrustedSurfaceRegistry {

  private static final int MAX_ENTRIES = 1024;
  private static final Duration DEFAULT_TTL = Duration.ofMinutes(15);
  private static final SecureRandom RANDOM = new SecureRandom();

  private final Clock clock;
  private final Duration ttl;
  private final Map<String, Binding> bindings = new ConcurrentHashMap<>();

  public TrustedSurfaceRegistry() {
    this(Clock.systemUTC(), DEFAULT_TTL);
  }

  public TrustedSurfaceRegistry(Clock clock, Duration ttl) {
    this.clock = Objects.requireNonNull(clock, "clock must not be null");
    this.ttl = Objects.requireNonNull(ttl, "ttl must not be null");
  }

  public IssuedBinding issue(
      Actor actor, String surfaceId, String resourceId, A2uiProtocol.ActionType actionType) {
    evictExpired();
    if (bindings.size() >= MAX_ENTRIES) {
      bindings.clear();
    }
    String token = randomToken();
    Instant expiresAt = clock.instant().plus(ttl);
    Binding binding =
        new Binding(
            token, actor.accountId().toString(), surfaceId, resourceId, actionType, expiresAt);
    bindings.put(token, binding);
    return new IssuedBinding(token, expiresAt);
  }

  public ValidationOutcome consume(
      Actor actor,
      String token,
      String surfaceId,
      String resourceId,
      A2uiProtocol.ActionType actionType) {
    if (token == null || token.isBlank()) {
      return ValidationOutcome.rejected(RejectionReason.UNKNOWN_OR_REPLAYED);
    }
    Binding binding = bindings.get(token);
    if (binding == null) {
      return ValidationOutcome.rejected(RejectionReason.UNKNOWN_OR_REPLAYED);
    }
    if (clock.instant().isAfter(binding.expiresAt())) {
      bindings.remove(token, binding);
      return ValidationOutcome.rejected(RejectionReason.EXPIRED);
    }
    if (!binding.actorId().equals(actor.accountId().toString())) {
      return ValidationOutcome.rejected(RejectionReason.ACTOR_MISMATCH);
    }
    if (!binding.surfaceId().equals(surfaceId)) {
      return ValidationOutcome.rejected(RejectionReason.SURFACE_MISMATCH);
    }
    if (!binding.resourceId().equals(resourceId)) {
      return ValidationOutcome.rejected(RejectionReason.RESOURCE_MISMATCH);
    }
    if (binding.actionType() != actionType) {
      return ValidationOutcome.rejected(RejectionReason.ACTION_MISMATCH);
    }
    if (!bindings.remove(token, binding)) {
      return ValidationOutcome.rejected(RejectionReason.UNKNOWN_OR_REPLAYED);
    }
    return ValidationOutcome.ok();
  }

  public void revokeForResource(String resourceId) {
    bindings.values().removeIf(binding -> binding.resourceId().equals(resourceId));
  }

  public void revokeForActor(Actor actor) {
    String actorId = actor.accountId().toString();
    bindings.values().removeIf(binding -> binding.actorId().equals(actorId));
  }

  private void evictExpired() {
    Instant now = clock.instant();
    bindings.values().removeIf(binding -> now.isAfter(binding.expiresAt()));
  }

  private static String randomToken() {
    byte[] bytes = new byte[24];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public enum RejectionReason {
    UNKNOWN_OR_REPLAYED,
    EXPIRED,
    ACTOR_MISMATCH,
    SURFACE_MISMATCH,
    RESOURCE_MISMATCH,
    ACTION_MISMATCH
  }

  public record IssuedBinding(String actionToken, Instant expiresAt) {}

  public record ValidationOutcome(boolean accepted, RejectionReason reason) {
    static ValidationOutcome ok() {
      return new ValidationOutcome(true, null);
    }

    static ValidationOutcome rejected(RejectionReason reason) {
      return new ValidationOutcome(false, Objects.requireNonNull(reason));
    }
  }

  private record Binding(
      String token,
      String actorId,
      String surfaceId,
      String resourceId,
      A2uiProtocol.ActionType actionType,
      Instant expiresAt) {}
}
