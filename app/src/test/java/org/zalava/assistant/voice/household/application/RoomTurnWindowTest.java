package org.zalava.assistant.voice.household.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.zalava.assistant.voice.household.application.RoomTurnWindow.Exchange;

class RoomTurnWindowTest {
  @Test
  void enforcesSlidingWindowTtlRevisionIsolationAndRoomCap() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-20T18:00:00Z"));
    RoomTurnWindow window = new RoomTurnWindow(clock, Duration.ofSeconds(60));

    assertThat(window.recent(null, 1)).isEmpty();
    assertThat(window.recent("living", 0)).isEmpty();
    window.record("living", 1, " ", "ignored");
    assertThat(window.recent("living", 1)).isEmpty();

    for (int i = 1; i <= 6; i++) {
      window.record("living", 1, "q" + i, "a" + i);
    }
    assertThat(window.recent("living", 1))
        .containsExactly(
            new Exchange("q3", "a3"),
            new Exchange("q4", "a4"),
            new Exchange("q5", "a5"),
            new Exchange("q6", "a6"));

    // Long messages are clipped.
    window.record("living", 1, "u".repeat(600), "r".repeat(600));
    var last = window.recent("living", 1).getLast();
    assertThat(last.userText()).hasSize(RoomTurnWindow.MAX_MESSAGE_CHARS);
    assertThat(last.assistantText()).hasSize(RoomTurnWindow.MAX_MESSAGE_CHARS);

    // Revision change hides and replaces history.
    assertThat(window.recent("living", 2)).isEmpty();
    window.record("living", 2, "new", "reply");
    assertThat(window.recent("living", 2)).containsExactly(new Exchange("new", "reply"));

    // Clear removes room state.
    window.clear("living");
    window.clear(null);
    assertThat(window.recent("living", 2)).isEmpty();

    // TTL expiry prunes old entries.
    window.record("kitchen", 1, "hello", "hi");
    clock.advance(Duration.ofSeconds(61));
    assertThat(window.recent("kitchen", 1)).isEmpty();

    // Room capacity cap evicts oldest room.
    for (int i = 0; i < RoomTurnWindow.MAX_ROOMS + 2; i++) {
      window.record("room-" + i, 1, "q", "a");
    }
    assertThat(window.recent("room-0", 1)).isEmpty();
    assertThat(window.recent("room-" + (RoomTurnWindow.MAX_ROOMS + 1), 1)).hasSize(1);
  }

  private static final class MutableClock extends Clock {
    private Instant instant;

    private MutableClock(Instant instant) {
      this.instant = instant;
    }

    void advance(Duration duration) {
      this.instant = this.instant.plus(duration);
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return instant;
    }
  }
}
