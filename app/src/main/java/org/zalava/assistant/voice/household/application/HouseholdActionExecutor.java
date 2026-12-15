package org.zalava.assistant.voice.household.application;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator.RoomPrincipal;
import org.zalava.assistant.voice.household.domain.HouseholdScope;

/** Enforces room policy on the complete immutable invocation immediately before dispatch. */
public final class HouseholdActionExecutor {
  private static final int MAX_FIELDS = 256;
  private static final int MAX_DEPTH = 6;
  private static final int MAX_STRING_LENGTH = 4096;
  private final ScopeLeases scopes;
  private final Operations operations;

  public HouseholdActionExecutor(ScopeLeases scopes, Operations operations) {
    this.scopes = Objects.requireNonNull(scopes);
    this.operations = Objects.requireNonNull(operations);
  }

  public Outcome execute(Request request) {
    if (request == null
        || request.principal() == null
        || request.providerId() == null
        || request.operation() == null
        || request.principal().revision() < 1) return Outcome.DENIED;
    final Map<String, Object> arguments;
    try {
      arguments = snapshot(request.arguments(), 0, new int[] {0});
    } catch (RuntimeException invalid) {
      return Outcome.DENIED;
    }
    boolean dispatched = false;
    try (ScopeLease scope = scopes.acquire(request.principal().roomId()).orElse(null)) {
      if (scope == null
          || scope.value() == null
          || !request.principal().roomId().equals(scope.value().roomId())
          || scope.value().revision() != request.principal().revision()) return Outcome.DENIED;
      var policy = scope.value();
      if (policy.status() != HouseholdScope.Status.ACTIVE) return Outcome.DENIED;
      dispatched = true;
      return operations.invoke(
          request.principal(),
          request.providerId(),
          request.operation(),
          arguments,
          binding -> policy.allows(request.providerId(), binding, request.operation(), arguments));
    } catch (RuntimeException failure) {
      return dispatched ? Outcome.UNKNOWN : Outcome.FAILED;
    }
  }

  private static Map<String, Object> snapshot(Map<?, ?> values, int depth, int[] count) {
    if (values == null || depth > MAX_DEPTH)
      throw new IllegalArgumentException("invalid arguments");
    Map<String, Object> result = new LinkedHashMap<>();
    for (var entry : values.entrySet()) {
      if (++count[0] > MAX_FIELDS
          || !(entry.getKey() instanceof String key)
          || key.length() > MAX_STRING_LENGTH)
        throw new IllegalArgumentException("invalid argument key");
      Object value = entry.getValue();
      if (value instanceof Map<?, ?> child) value = snapshot(child, depth + 1, count);
      else if (value instanceof String text) {
        if (text.length() > MAX_STRING_LENGTH)
          throw new IllegalArgumentException("argument too long");
      } else if (value instanceof Double number) {
        if (!Double.isFinite(number)) throw new IllegalArgumentException("invalid number");
      } else if (value instanceof Float number) {
        if (!Float.isFinite(number)) throw new IllegalArgumentException("invalid number");
      } else if (!(value instanceof Boolean
          || value instanceof Byte
          || value instanceof Short
          || value instanceof Integer
          || value instanceof Long
          || value instanceof BigDecimal
          || value instanceof BigInteger))
        throw new IllegalArgumentException("invalid argument value");
      result.put(key, value);
    }
    return Map.copyOf(result);
  }

  public record Request(
      RoomPrincipal principal, String providerId, String operation, Map<String, ?> arguments) {}

  public enum Outcome {
    EXECUTED,
    DENIED,
    FAILED,
    UNKNOWN
  }

  /** The lease must prevent revocation or replacement from racing the dispatch decision. */
  public interface ScopeLeases {
    Optional<ScopeLease> acquire(String roomId);
  }

  public interface ScopeLease extends AutoCloseable {
    HouseholdScope value();

    @Override
    void close();
  }

  /** Check authorization inside the provider lifecycle lock before calling the tool. */
  public interface Operations {
    Outcome invoke(
        RoomPrincipal principal,
        String providerId,
        String operation,
        Map<String, Object> arguments,
        Predicate<UUID> authorized);
  }
}
