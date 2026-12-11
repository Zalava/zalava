package org.zalava.assistant.voice.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.zalava.api.extensions.speech.SpeechAudioFormat;
import org.zalava.api.extensions.speech.SpeechCapabilities;

class VoiceAudioNegotiatorTest {

  private static final SpeechAudioFormat WAV_PCM_16K =
      new SpeechAudioFormat("wav", "pcm_s16le", 16_000);
  private static final SpeechAudioFormat WAV_PCM_24K = new SpeechAudioFormat("wav", "pcm", 24_000);
  private static final SpeechAudioFormat WEBM_OPUS_48K =
      new SpeechAudioFormat("webm", "opus", 48_000);
  private static final SpeechAudioFormat MP3_24K = new SpeechAudioFormat("mp3", "mp3", 24_000);

  @Test
  void negotiatesNormalizedInputMediaTypesAndCodecParameters() {
    SpeechCapabilities capabilities =
        new SpeechCapabilities(Set.of(WAV_PCM_16K, WEBM_OPUS_48K), false, 1024 * 1024);

    assertThat(VoiceAudioNegotiator.negotiateInput("audio/webm;codecs=opus", capabilities))
        .isEqualTo(WEBM_OPUS_48K);
    assertThat(VoiceAudioNegotiator.negotiateInput("audio/x-wav", capabilities))
        .isEqualTo(WAV_PCM_16K);
    assertThat(VoiceAudioNegotiator.acceptedInputMediaTypes(capabilities))
        .containsExactly("audio/webm", "audio/wav");
  }

  @Test
  void rejectsUnsupportedInputMediaType() {
    SpeechCapabilities capabilities = new SpeechCapabilities(Set.of(WAV_PCM_16K), false, 1024);

    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(() -> VoiceAudioNegotiator.negotiateInput("audio/flac", capabilities))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.UNSUPPORTED_FORMAT);
  }

  @Test
  void rejectsMissingCaptureMetadataAndUndeclaredFormats() {
    var empty = new SpeechCapabilities(Set.of(), false, 1024);
    var wavOnly = new SpeechCapabilities(Set.of(WAV_PCM_16K), false, 1024);
    assertThat(VoiceAudioNegotiator.acceptedInputMediaTypes(empty)).isEmpty();
    assertThat(VoiceAudioNegotiator.negotiateSynthesis(empty)).isEmpty();
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(() -> VoiceAudioNegotiator.negotiateInput("audio/wav", empty))
        .withMessageContaining("no supported audio formats");
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(() -> VoiceAudioNegotiator.negotiateInput(null, wavOnly))
        .withMessageContaining("missing content type");
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(() -> VoiceAudioNegotiator.negotiateInput("audio/ogg", wavOnly))
        .withMessageContaining("does not support audio/ogg");
  }

  @Test
  void negotiatesDeclaredOggAndMp3AndUsesAlternativePlayableRates() {
    var ogg = new SpeechAudioFormat("ogg", "opus", 16_000);
    var alternativeWebm = new SpeechAudioFormat("webm", "opus", 24_000);
    var alternativeMp3 = new SpeechAudioFormat("mp3", "mp3", 48_000);
    var pcm = new SpeechAudioFormat("pcm", "pcm_s16le", 24_000);
    var capabilities =
        new SpeechCapabilities(Set.of(ogg, alternativeWebm, alternativeMp3, pcm), false, 1024);
    assertThat(VoiceAudioNegotiator.acceptedInputMediaTypes(capabilities))
        .containsExactly("audio/webm", "audio/ogg", "audio/mpeg");
    assertThat(VoiceAudioNegotiator.negotiateInput("audio/ogg", capabilities)).isEqualTo(ogg);
    assertThat(VoiceAudioNegotiator.negotiateInput("audio/mp3", capabilities))
        .isEqualTo(alternativeMp3);
    assertThat(VoiceAudioNegotiator.negotiateInput("audio/webm", capabilities))
        .isEqualTo(alternativeWebm);
    assertThat(VoiceAudioNegotiator.negotiateSynthesis(capabilities)).contains(alternativeMp3);
    assertThat(
            VoiceAudioNegotiator.negotiateSynthesis(
                new SpeechCapabilities(Set.of(pcm), true, 1024)))
        .isEmpty();
  }

  @Test
  void prefersWav24kOrMp3ForSynthesisPlayback() {
    SpeechCapabilities wavAndMp3 =
        new SpeechCapabilities(Set.of(MP3_24K, WAV_PCM_24K), true, 1024 * 1024);
    assertThat(VoiceAudioNegotiator.negotiateSynthesis(wavAndMp3)).contains(MP3_24K);
    assertThat(
            VoiceAudioNegotiator.negotiateSynthesis(
                new SpeechCapabilities(wavAndMp3.formats(), false, wavAndMp3.maxBytes())))
        .contains(WAV_PCM_24K);
    assertThat(VoiceAudioNegotiator.mediaTypeFor(WAV_PCM_24K)).isEqualTo("audio/wav");

    SpeechCapabilities mp3Only = new SpeechCapabilities(Set.of(MP3_24K), true, 1024 * 1024);
    assertThat(VoiceAudioNegotiator.negotiateSynthesis(mp3Only)).contains(MP3_24K);
    assertThat(VoiceAudioNegotiator.mediaTypeFor(MP3_24K)).isEqualTo("audio/mpeg");
  }
}
