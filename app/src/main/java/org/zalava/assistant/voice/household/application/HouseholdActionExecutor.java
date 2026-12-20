package org.zalava.assistant.voice.household.application;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator.RoomPrincipal;
import org.zalava.assistant.voice.household.domain.HouseholdScope;

/** Enforces room policy on the complete immutable invocation immediately before dispatch. */
public final class HouseholdActionExecutor {
  private static final int MAX_FIELDS = 256;
  private static final int MAX_DEPTH = 6;
  private static final int MAX_LIST_ITEMS = 32;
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

  /** Executes a room-granted conversational tool while holding the scope lease. */
  public ToolExecution executeTool(Request request) {
    if (request == null
        || request.principal() == null
        || request.providerId() == null
        || request.operation() == null
        || request.principal().revision() < 1) return ToolExecution.denied();
    final Map<String, Object> arguments;
    try {
      arguments = snapshot(request.arguments(), 0, new int[] {0});
    } catch (RuntimeException invalid) {
      return ToolExecution.denied();
    }
    boolean dispatched = false;
    try (ScopeLease scope = scopes.acquire(request.principal().roomId()).orElse(null)) {
      if (scope == null
          || scope.value() == null
          || !request.principal().roomId().equals(scope.value().roomId())
          || scope.value().revision() != request.principal().revision())
        return ToolExecution.denied();
      var policy = scope.value();
      if (policy.status() != HouseholdScope.Status.ACTIVE) return ToolExecution.denied();
      dispatched = true;
      return operations.invokeTool(
          request.principal(),
          request.providerId(),
          request.operation(),
          arguments,
          (binding, sideEffecting) ->
              policy.allowsTool(request.providerId(), binding, request.operation(), sideEffecting));
    } catch (RuntimeException failure) {
      return dispatched ? ToolExecution.unknown() : ToolExecution.failed(null);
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
      result.put(key, snapshotValue(entry.getValue(), depth + 1, count));
    }
    return Map.copyOf(result);
  }

  private static Object snapshotValue(Object value, int depth, int[] count) {
    if (value instanceof Map<?, ?> child) return snapshot(child, depth, count);
    if (value instanceof List<?> items) return snapshotList(items, depth, count);
    validateScalar(value);
    return value;
  }

  private static List<Object> snapshotList(List<?> items, int depth, int[] count) {
    if (depth > MAX_DEPTH || items.size() > MAX_LIST_ITEMS)
      throw new IllegalArgumentException("invalid list argument");
    List<Object> copy = new ArrayList<>(items.size());
    for (Object item : items) {
      if (++count[0] > MAX_FIELDS) throw new IllegalArgumentException("too many arguments");
      validateScalar(item);
      copy.add(item);
    }
    return List.copyOf(copy);
  }

  private static void validateScalar(Object value) {
    if (value instanceof String text) {
      if (text.length() > MAX_STRING_LENGTH)
        throw new IllegalArgumentException("argument too long");
      return;
    }
    if (value instanceof Double number) {
      if (!Double.isFinite(number)) throw new IllegalArgumentException("invalid number");
      return;
    }
    if (value instanceof Float number) {
      if (!Float.isFinite(number)) throw new IllegalArgumentException("invalid number");
      return;
    }
    if (!(value instanceof Boolean
        || value instanceof Byte
        || value instanceof Short
        || value instanceof Integer
        || value instanceof Long
        || value instanceof BigDecimal
        || value instanceof BigInteger))
      throw new IllegalArgumentException("invalid argument value");
  }

  public record Request(
      RoomPrincipal principal, String providerId, String operation, Map<String, ?> arguments) {}

  public record ToolExecution(Outcome outcome, Object content) {
    public ToolExecution {
      Objects.requireNonNull(outcome, "outcome");
    }

    public static ToolExecution denied() {
      return new ToolExecution(Outcome.DENIED, null);
    }

    public static ToolExecution failed(Object content) {
      return new ToolExecution(Outcome.FAILED, content);
    }

    public static ToolExecution unknown() {
      return new ToolExecution(Outcome.UNKNOWN, null);
    }
  }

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

    default ToolExecution invokeTool(
        RoomPrincipal principal,
        String providerId,
        String operation,
        Map<String, Object> arguments,
        BiPredicate<UUID, Boolean> authorized) {
      return ToolExecution.denied();
    }
  }
}
