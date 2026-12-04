package org.zalava.assistant.agent;

import java.util.Optional;
import java.util.function.Supplier;

/** Host-issued execution identity; never taken from model text or client metadata. */
public final class AgentRunContext {
  public static final String KEY = "zalava.runId";
  private static final ScopedValue<Optional<String>> CURRENT = ScopedValue.newInstance();

  private AgentRunContext() {}

  public static Optional<String> current() {
    return CURRENT.isBound() ? CURRENT.get() : Optional.empty();
  }

  public static <T> T call(String id, Supplier<T> operation) {
    return ScopedValue.where(CURRENT, Optional.ofNullable(id)).call(operation::get);
  }
}
