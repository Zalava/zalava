package org.zalava.assistant.voice.household.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Ephemeral bounded short-term turn memory isolated per room and scope revision. */
public final class RoomTurnWindow {
  public static final int MAX_ROOMS = 64;
  public static final int MAX_EXCHANGES = 4;
  public static final int MAX_MESSAGE_CHARS = 500;
  public static final Duration DEFAULT_TTL = Duration.ofSeconds(60);

  private final Clock clock;
  private final Duration ttl;
  private final Map<String, RoomBuffer> buffers = new LinkedHashMap<>();

  public RoomTurnWindow() {
    this(Clock.systemUTC(), DEFAULT_TTL);
  }

  public RoomTurnWindow(Clock clock, Duration ttl) {
    this.clock = Objects.requireNonNull(clock, "clock");
    this.ttl = Objects.requireNonNull(ttl, "ttl");
  }

  public synchronized List<Exchange> recent(String roomId, long revision) {
    if (roomId == null || roomId.isBlank() || revision < 1) return List.of();
    Instant now = clock.instant();
    pruneExpired(now);
    RoomBuffer buffer = buffers.get(roomId);
    if (buffer == null || buffer.revision != revision) return List.of();
    return List.copyOf(buffer.exchanges);
  }

  public synchronized void record(
      String roomId, long revision, String userText, String assistantText) {
    if (roomId == null
        || roomId.isBlank()
        || revision < 1
        || userText == null
        || userText.isBlank()
        || assistantText == null
        || assistantText.isBlank()) return;
    Instant now = clock.instant();
    pruneExpired(now);
    RoomBuffer buffer = buffers.get(roomId);
    if (buffer == null || buffer.revision != revision) {
      buffer = new RoomBuffer(revision, now);
      buffers.remove(roomId);
      while (buffers.size() >= MAX_ROOMS) {
        Iterator<String> oldest = buffers.keySet().iterator();
        oldest.next();
        oldest.remove();
      }
      buffers.put(roomId, buffer);
    } else {
      buffer.updatedAt = now;
    }
    while (buffer.exchanges.size() >= MAX_EXCHANGES) {
      buffer.exchanges.removeFirst();
    }
    buffer.exchanges.addLast(new Exchange(clip(userText), clip(assistantText)));
  }

  public synchronized void clear(String roomId) {
    if (roomId != null) buffers.remove(roomId);
  }

  private void pruneExpired(Instant now) {
    Instant cutoff = now.minus(ttl);
    buffers.values().removeIf(buffer -> buffer.updatedAt.isBefore(cutoff));
  }

  private static String clip(String text) {
    String trimmed = text.strip();
    return trimmed.length() <= MAX_MESSAGE_CHARS
        ? trimmed
        : trimmed.substring(0, MAX_MESSAGE_CHARS);
  }

  public record Exchange(String userText, String assistantText) {}

  private static final class RoomBuffer {
    private final long revision;
    private final Deque<Exchange> exchanges = new ArrayDeque<>();
    private Instant updatedAt;

    private RoomBuffer(long revision, Instant updatedAt) {
      this.revision = revision;
      this.updatedAt = updatedAt;
    }
  }
}
