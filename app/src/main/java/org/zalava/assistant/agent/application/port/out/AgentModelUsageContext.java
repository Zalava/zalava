package org.zalava.assistant.agent.application.port.out;

import java.util.Optional;

/** Captures provider-reported token usage and streaming TTFT from the active model invocation. */
public final class AgentModelUsageContext {
  private static final ThreadLocal<UsageSnapshot> CURRENT = new ThreadLocal<>();

  private AgentModelUsageContext() {}

  public record UsageSnapshot(
      Integer promptTokens, Integer completionTokens, Integer totalTokens, Long ttftMillis) {}

  public static void clear() {
    CURRENT.remove();
  }

  public static void record(
      Integer promptTokens, Integer completionTokens, Integer totalTokens, Long ttftMillis) {
    CURRENT.set(new UsageSnapshot(promptTokens, completionTokens, totalTokens, ttftMillis));
  }

  public static Optional<UsageSnapshot> consume() {
    UsageSnapshot snapshot = CURRENT.get();
    CURRENT.remove();
    return Optional.ofNullable(snapshot);
  }
}
