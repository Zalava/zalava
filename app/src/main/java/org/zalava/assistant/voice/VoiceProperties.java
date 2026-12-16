package org.zalava.assistant.voice;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.zalava.assistant.voice.domain.VoiceChannelSettings;
import org.zalava.assistant.voice.household.application.HouseholdVoice.Language;
import org.zalava.assistant.voice.household.application.RoomProvisioning;

@ConfigurationProperties(prefix = "agent.voice")
public class VoiceProperties {

  private Map<String, RoomProvisioning.Command> roomCommands = Map.of();
  private Language roomLanguage = Language.EN;

  public Language getRoomLanguage() {
    return roomLanguage;
  }

  public void setRoomLanguage(Language roomLanguage) {
    this.roomLanguage = Objects.requireNonNull(roomLanguage);
  }

  public Map<String, RoomProvisioning.Command> getRoomCommands() {
    return roomCommands;
  }

  public void setRoomCommands(Map<String, RoomProvisioning.Command> commands) {
    roomCommands = commands == null ? Map.of() : Map.copyOf(commands);
  }

  private long maxBytes = 10L * 1024L * 1024L;
  private final Telegram telegram = new Telegram();
  private final StatusMessages statusMessages = new StatusMessages();
  private final Channel channel = new Channel();

  public long getMaxBytes() {
    return maxBytes;
  }

  public void setMaxBytes(long maxBytes) {
    this.maxBytes = maxBytes;
  }

  public Telegram getTelegram() {
    return telegram;
  }

  public StatusMessages getStatusMessages() {
    return statusMessages;
  }

  public Channel getChannel() {
    return channel;
  }

  public VoiceChannelSettings toChannelSettings() {
    return new VoiceChannelSettings(
        channel.getMaxInputBytes(),
        channel.getMaxOutputBytes(),
        Duration.ofSeconds(channel.getRecognitionTimeoutSeconds()),
        Duration.ofSeconds(channel.getSynthesisTimeoutSeconds()),
        channel.getMaxSpokenChars());
  }

  public static final class Telegram {

    private boolean enabled = false;

    public boolean isEnabled() {
      return enabled;
    }

    public void setEnabled(boolean enabled) {
      this.enabled = enabled;
    }
  }

  public static final class StatusMessages {

    private boolean enabled = true;

    public boolean isEnabled() {
      return enabled;
    }

    public void setEnabled(boolean enabled) {
      this.enabled = enabled;
    }
  }

  public static final class Channel {

    private long maxInputBytes = VoiceChannelSettings.DEFAULT_MAX_INPUT_BYTES;
    private long maxOutputBytes = VoiceChannelSettings.DEFAULT_MAX_OUTPUT_BYTES;
    private long recognitionTimeoutSeconds =
        VoiceChannelSettings.DEFAULT_RECOGNITION_DEADLINE.toSeconds();
    private long synthesisTimeoutSeconds =
        VoiceChannelSettings.DEFAULT_SYNTHESIS_DEADLINE.toSeconds();
    private int maxSpokenChars = VoiceChannelSettings.DEFAULT_MAX_SPOKEN_CHARS;

    public long getMaxInputBytes() {
      return maxInputBytes;
    }

    public void setMaxInputBytes(long maxInputBytes) {
      this.maxInputBytes = maxInputBytes;
    }

    public long getMaxOutputBytes() {
      return maxOutputBytes;
    }

    public void setMaxOutputBytes(long maxOutputBytes) {
      this.maxOutputBytes = maxOutputBytes;
    }

    public long getRecognitionTimeoutSeconds() {
      return recognitionTimeoutSeconds;
    }

    public void setRecognitionTimeoutSeconds(long recognitionTimeoutSeconds) {
      this.recognitionTimeoutSeconds = recognitionTimeoutSeconds;
    }

    public long getSynthesisTimeoutSeconds() {
      return synthesisTimeoutSeconds;
    }

    public void setSynthesisTimeoutSeconds(long synthesisTimeoutSeconds) {
      this.synthesisTimeoutSeconds = synthesisTimeoutSeconds;
    }

    public int getMaxSpokenChars() {
      return maxSpokenChars;
    }

    public void setMaxSpokenChars(int maxSpokenChars) {
      this.maxSpokenChars = maxSpokenChars;
    }
  }
}
