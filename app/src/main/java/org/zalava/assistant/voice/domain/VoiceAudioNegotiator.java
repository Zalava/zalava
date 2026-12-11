package org.zalava.assistant.voice.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.zalava.api.extensions.speech.SpeechAudioFormat;
import org.zalava.api.extensions.speech.SpeechCapabilities;

/**
 * Negotiates audio container/codec/sample-rate profiles between browser media types and active
 * speech service capabilities.
 */
public final class VoiceAudioNegotiator {
  private static final String CONTAINER_WAV = "wav";
  private static final String CONTAINER_WEBM = "webm";
  private static final String CONTAINER_OGG = "ogg";
  private static final String CONTAINER_MP3 = "mp3";

  private static final Map<String, String> MIME_TO_CONTAINER =
      Map.of(
          "audio/wav", CONTAINER_WAV,
          "audio/x-wav", CONTAINER_WAV,
          "audio/wave", CONTAINER_WAV,
          "audio/vnd.wave", CONTAINER_WAV,
          "audio/webm", CONTAINER_WEBM,
          "audio/ogg", CONTAINER_OGG,
          "audio/mpeg", CONTAINER_MP3,
          "audio/mp3", CONTAINER_MP3);

  private static final Map<String, String> CONTAINER_TO_MEDIA_TYPE =
      Map.of(
          CONTAINER_WAV, "audio/wav",
          CONTAINER_WEBM, "audio/webm",
          CONTAINER_OGG, "audio/ogg",
          CONTAINER_MP3, "audio/mpeg");

  private static final List<String> ORDERED_INPUT_CONTAINERS =
      List.of(CONTAINER_WEBM, CONTAINER_OGG, CONTAINER_WAV, CONTAINER_MP3);

  private static final List<SpeechAudioFormat> PREFERRED_SYNTHESIS_FORMATS =
      List.of(
          new SpeechAudioFormat(CONTAINER_WAV, "pcm", 24_000),
          new SpeechAudioFormat(CONTAINER_WAV, "pcm_s16le", 24_000),
          new SpeechAudioFormat(CONTAINER_WAV, "pcm_s16le", 16_000),
          new SpeechAudioFormat(CONTAINER_WAV, "pcm", 16_000),
          new SpeechAudioFormat(CONTAINER_MP3, "mp3", 24_000),
          new SpeechAudioFormat(CONTAINER_OGG, "opus", 24_000));

  private VoiceAudioNegotiator() {}

  public static SpeechAudioFormat negotiateInput(
      String contentType, SpeechCapabilities capabilities) {
    if (capabilities == null || capabilities.formats().isEmpty()) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.UNSUPPORTED_FORMAT,
          "Speech recognition provider declared no supported audio formats");
    }
    String normalized = normalizeMediaType(contentType);
    String container = MIME_TO_CONTAINER.get(normalized);
    if (container == null) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.UNSUPPORTED_FORMAT,
          "Unsupported audio format: "
              + (normalized.isEmpty() ? "missing content type" : normalized));
    }
    return selectInputFormatForContainer(container, capabilities.formats())
        .orElseThrow(
            () ->
                new VoiceChannelException(
                    VoiceChannelException.Reason.UNSUPPORTED_FORMAT,
                    "Speech recognition does not support " + normalized));
  }

  public static List<String> acceptedInputMediaTypes(SpeechCapabilities capabilities) {
    if (capabilities == null || capabilities.formats().isEmpty()) {
      return List.of();
    }
    Set<String> declaredContainers = new LinkedHashSet<>();
    for (SpeechAudioFormat format : capabilities.formats()) {
      declaredContainers.add(format.container().toLowerCase(Locale.ROOT));
    }
    List<String> accepted = new ArrayList<>();
    for (String container : ORDERED_INPUT_CONTAINERS) {
      if (declaredContainers.contains(container)) {
        String mediaType = CONTAINER_TO_MEDIA_TYPE.get(container);
        if (mediaType != null) {
          accepted.add(mediaType);
        }
      }
    }
    return List.copyOf(accepted);
  }

  public static Optional<SpeechAudioFormat> negotiateSynthesis(SpeechCapabilities capabilities) {
    if (capabilities == null || capabilities.formats().isEmpty()) {
      return Optional.empty();
    }
    Set<SpeechAudioFormat> declared = capabilities.formats();
    if (capabilities.streaming()) {
      // Prefer a self-framing stream so the browser can start without knowing the total length.
      Optional<SpeechAudioFormat> mpeg =
          declared.stream()
              .filter(format -> CONTAINER_MP3.equalsIgnoreCase(format.container()))
              .min(Comparator.comparing(SpeechAudioFormat::key));
      if (mpeg.isPresent()) {
        return mpeg;
      }
    }
    for (SpeechAudioFormat preferred : PREFERRED_SYNTHESIS_FORMATS) {
      if (declared.contains(preferred)) {
        return Optional.of(preferred);
      }
    }
    return declared.stream()
        .filter(
            format ->
                CONTAINER_TO_MEDIA_TYPE.containsKey(format.container().toLowerCase(Locale.ROOT)))
        .min(Comparator.comparing(SpeechAudioFormat::key));
  }

  public static String mediaTypeFor(SpeechAudioFormat format) {
    if (format == null) {
      return null;
    }
    String container = format.container().toLowerCase(Locale.ROOT);
    return CONTAINER_TO_MEDIA_TYPE.getOrDefault(container, "application/octet-stream");
  }

  private static Optional<SpeechAudioFormat> selectInputFormatForContainer(
      String container, Set<SpeechAudioFormat> declared) {
    List<SpeechAudioFormat> matching =
        declared.stream().filter(format -> format.container().equalsIgnoreCase(container)).toList();
    if (matching.isEmpty()) {
      return Optional.empty();
    }
    if (CONTAINER_WAV.equals(container)) {
      return firstMatching(
          matching,
          List.of(
              new SpeechAudioFormat(CONTAINER_WAV, "pcm_s16le", 16_000),
              new SpeechAudioFormat(CONTAINER_WAV, "pcm", 16_000),
              new SpeechAudioFormat(CONTAINER_WAV, "pcm_s16le", 24_000),
              new SpeechAudioFormat(CONTAINER_WAV, "pcm", 24_000)));
    }
    if (CONTAINER_WEBM.equals(container)) {
      return firstMatching(
          matching, List.of(new SpeechAudioFormat(CONTAINER_WEBM, "opus", 48_000)));
    }
    if (CONTAINER_OGG.equals(container)) {
      return firstMatching(
          matching,
          List.of(
              new SpeechAudioFormat(CONTAINER_OGG, "opus", 48_000),
              new SpeechAudioFormat(CONTAINER_OGG, "opus", 16_000)));
    }
    return matching.stream().min(Comparator.comparing(SpeechAudioFormat::key));
  }

  private static Optional<SpeechAudioFormat> firstMatching(
      List<SpeechAudioFormat> matching, List<SpeechAudioFormat> preferred) {
    for (SpeechAudioFormat candidate : preferred) {
      if (matching.contains(candidate)) {
        return Optional.of(candidate);
      }
    }
    return matching.stream().min(Comparator.comparing(SpeechAudioFormat::key));
  }

  private static String normalizeMediaType(String contentType) {
    if (contentType == null) {
      return "";
    }
    int separator = contentType.indexOf(';');
    String base = separator >= 0 ? contentType.substring(0, separator) : contentType;
    return base.trim().toLowerCase(Locale.ROOT);
  }
}
