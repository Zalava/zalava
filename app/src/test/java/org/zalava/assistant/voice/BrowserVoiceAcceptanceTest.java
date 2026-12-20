package org.zalava.assistant.voice;

import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.options.AriaRole;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.zalava.api.InvocationContext;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ProviderFactoryContext;
import org.zalava.api.ProviderFactoryDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaOperationResult;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaServiceContract;
import org.zalava.api.ZalavaServiceDescriptor;
import org.zalava.api.ZalavaServiceFactory;
import org.zalava.api.ZalavaServiceFactoryContext;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.api.extensions.speech.SpeechAudioFormat;
import org.zalava.api.extensions.speech.SpeechCapabilities;
import org.zalava.api.extensions.speech.SpeechRecognition;
import org.zalava.api.extensions.speech.SpeechSynthesis;
import org.zalava.capabilities.discovery.adapter.out.springai.ZalavaToolCallbackNames;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.support.BrowserZalavaAcceptanceTest;
import org.zalava.support.DelegatingTestChatModel;
import reactor.core.publisher.Flux;

/** End-to-end Playwright browser acceptance test for Chat push-to-talk and speaker playback. */
@BrowserZalavaAcceptanceTest
@Import(BrowserVoiceAcceptanceTest.BrowserVoiceConfiguration.class)
class BrowserVoiceAcceptanceTest {

  private static final SpeechAudioFormat WAV_16K =
      new SpeechAudioFormat("wav", "pcm_s16le", 16_000);
  private static final SpeechAudioFormat MP3_24K = new SpeechAudioFormat("mp3", "mp3", 24_000);

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;
  @Autowired private DelegatingTestChatModel chatModel;
  @Autowired private VoiceFixtureState fixtureState;

  private String login;

  @BeforeEach
  void resetFixture() {
    chatModel.use(browserVoiceChatModel());
    login = "browser-voice-user-" + UUID.randomUUID();
    var account = accounts.create(login, "BrowserVoiceUser-123", AccountRole.ADMIN);
    accounts.changePassword(account.id(), "BrowserVoiceUser-123", "BrowserVoiceUser-456");
    fixtureState.transcript.set("Enciende la lámpara del salón");
    fixtureState.toolExecuted.set(false);
    fixtureState.recognitionFinish.set(null);
    fixtureState.chatFinish.set(null);
    fixtureState.chatStarted.set(null);
    fixtureState.chatInterrupted.set(false);
    fixtureState.synthesisFinish.set(null);
    fixtureState.synthesisCancelled.set(false);
  }

  @Test
  void executesPushToTalkSpeakerPlaybackErrorRecoveryAndResponsiveLightDarkThemes(Browser browser)
      throws Exception {
    String screenshotRoot = System.getenv("ZALAVA_VOICE_SCREENSHOT_DIR");
    Path screenshotDir =
        screenshotRoot == null || screenshotRoot.isBlank() ? null : Path.of(screenshotRoot);
    if (screenshotDir != null) {
      Files.createDirectories(screenshotDir);
    }

    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      page.onPageError(error -> System.out.println("Voice browser error: " + error));
      var playbackStatus = new AtomicReference<Integer>();
      page.onResponse(
          response -> {
            if (response.url().endsWith("/chat/voice/speak")) {
              playbackStatus.set(response.status());
            }
          });
      installBrowserAudioStubs(page);
      signInDisposableAdmin(page);

      Locator ptt = page.getByTestId("voice-ptt-button");
      Locator mute = page.getByTestId("voice-mute-button");
      PlaywrightAssertions.assertThat(ptt).isVisible();
      PlaywrightAssertions.assertThat(ptt).isEnabled();
      PlaywrightAssertions.assertThat(ptt).hasAttribute("aria-pressed", "false");
      PlaywrightAssertions.assertThat(mute).isVisible();
      PlaywrightAssertions.assertThat(mute).hasAttribute("aria-pressed", "false");

      // 1. Two-phase streaming: transcript appears while chat is still thinking, then native
      // playback begins before the final audio chunk arrives.
      var synthesisFinish = new CountDownLatch(1);
      var chatFinish = new CountDownLatch(1);
      fixtureState.synthesisFinish.set(synthesisFinish);
      fixtureState.chatFinish.set(chatFinish);
      page.evaluate("window.__nativePlayback = true");
      ptt.click();
      var captureStatus = page.getByTestId("voice-status-bar");
      PlaywrightAssertions.assertThat(captureStatus).containsText("Listening");
      PlaywrightAssertions.assertThat(ptt).hasAttribute("aria-pressed", "true");
      if (screenshotDir != null) {
        page.setViewportSize(1440, 900);
        settleChatNavigation(page);
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(screenshotDir.resolve("voice-listening-desktop-light.png"))
                .setFullPage(true));
      }

      ptt.click();
      try {
        PlaywrightAssertions.assertThat(
                page.getByText(
                    "Enciende la lámpara del salón", new Page.GetByTextOptions().setExact(false)))
            .isVisible();
        PlaywrightAssertions.assertThat(captureStatus).containsText("Thinking");
        if (screenshotDir != null) {
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setPath(screenshotDir.resolve("voice-thinking-desktop-light.png"))
                  .setFullPage(true));
        }
      } finally {
        chatFinish.countDown();
      }
      PlaywrightAssertions.assertThat(
              page.getByText(
                  "He encendido la luz del salón", new Page.GetByTextOptions().setExact(false)))
          .isVisible();
      try {
        page.waitForFunction(
            "() => window.__lastAudio?.currentTime > 0.05",
            null,
            new Page.WaitForFunctionOptions().setTimeout(8_000));
        assertThat(synthesisFinish.getCount()).isOne();
        if (screenshotDir != null) {
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setPath(screenshotDir.resolve("voice-speaking-desktop-light.png"))
                  .setFullPage(true));
        }
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Stop audio")).click();
        assertThat(synthesisFinish.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(fixtureState.synthesisCancelled.get()).isTrue();
      } catch (TimeoutError timeout) {
        throw new AssertionError(
            "Audio did not start before the final chunk. HTTP status: "
                + playbackStatus.get()
                + " Player state: "
                + page.evaluate(
                    """
                    () => {
                      const audio = window.__lastAudio;
                      return audio && {
                        ready: audio.readyState, network: audio.networkState, paused: audio.paused,
                        error: audio.error?.message, state: document.querySelector('.voice-status-text')?.textContent,
                      };
                    }
                    """),
            timeout);
      } finally {
        synthesisFinish.countDown();
      }
      PlaywrightAssertions.assertThat(page.getByTestId("voice-status-bar")).isHidden();
      page.evaluate("window.__nativePlayback = false");

      // 2. Mute toggle state & keyboard focus
      mute.focus();
      PlaywrightAssertions.assertThat(mute).isFocused();
      page.keyboard().press("Enter");
      PlaywrightAssertions.assertThat(mute).hasAttribute("aria-pressed", "true");
      PlaywrightAssertions.assertThat(page.locator(".answer-speak-toggle").last()).isDisabled();
      mute.click();
      PlaywrightAssertions.assertThat(mute).hasAttribute("aria-pressed", "false");

      // 3. Autoplay failure shows actionable recovery bar and Play reply recovers
      page.evaluate("() => { window.__blockAutoplay = true; }");
      page.locator(".answer-speak-toggle").last().click();
      Locator statusBar = page.getByTestId("voice-status-bar");
      PlaywrightAssertions.assertThat(statusBar).isVisible();
      PlaywrightAssertions.assertThat(statusBar).containsText("Play reply");
      if (screenshotDir != null) {
        page.setViewportSize(390, 844);
        settleChatNavigation(page);
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(screenshotDir.resolve("voice-error-phone-light.png"))
                .setFullPage(true));
      }

      page.evaluate("() => { window.__blockAutoplay = false; }");
      int beforeRetry = ((Number) page.evaluate("() => window.__playedAudioCount")).intValue();
      statusBar
          .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Play reply"))
          .click();
      page.waitForFunction("c => window.__playedAudioCount > c", beforeRetry);

      // 4. Voice turn requiring tool confirmation renders authoritative inline approval card
      fixtureState.transcript.set("toggle_device");
      var recognitionFinish = new CountDownLatch(1);
      fixtureState.recognitionFinish.set(recognitionFinish);
      int playbacksBeforeMute = ((Number) page.evaluate("window.__playedAudioCount")).intValue();
      ptt.click();
      PlaywrightAssertions.assertThat(ptt).hasAttribute("aria-pressed", "true");
      ptt.click();
      try {
        PlaywrightAssertions.assertThat(statusBar).containsText("Transcribing");
        mute.click();
        PlaywrightAssertions.assertThat(mute).hasAttribute("aria-pressed", "true");
      } finally {
        recognitionFinish.countDown();
      }
      Locator approvalCard = page.locator("[data-trusted-approval='true']").first();
      PlaywrightAssertions.assertThat(approvalCard).isVisible();
      assertThat(fixtureState.toolExecuted.get()).isFalse();
      PlaywrightAssertions.assertThat(statusBar).isHidden();
      assertThat(((Number) page.evaluate("window.__playedAudioCount")).intValue())
          .isEqualTo(playbacksBeforeMute);
      mute.click();

      // 4b. Cancel while in Thinking state clears UI immediately and interrupts server chat turn.
      fixtureState.transcript.set("cancel_me");
      var cancelStarted = new CountDownLatch(1);
      var cancelFinish = new CountDownLatch(1);
      fixtureState.chatStarted.set(cancelStarted);
      fixtureState.chatFinish.set(cancelFinish);
      ptt.click();
      PlaywrightAssertions.assertThat(ptt).hasAttribute("aria-pressed", "true");
      ptt.click();
      try {
        assertThat(cancelStarted.await(8, TimeUnit.SECONDS)).isTrue();
        PlaywrightAssertions.assertThat(statusBar).containsText("Thinking");
        statusBar
            .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Cancel"))
            .click();
        PlaywrightAssertions.assertThat(statusBar).isHidden();
        PlaywrightAssertions.assertThat(ptt).isEnabled();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!fixtureState.chatInterrupted.get() && System.nanoTime() < deadline) {
          Thread.sleep(25);
        }
        assertThat(fixtureState.chatInterrupted.get()).isTrue();
      } finally {
        cancelFinish.countDown();
      }

      // 5. Responsive layout & zero horizontal overflow across desktop/tablet/phone in Light & Dark
      for (String theme : List.of("light", "dark")) {
        page.evaluate("t => document.documentElement.setAttribute('data-theme', t)", theme);
        for (int[] viewport : new int[][] {{1440, 900}, {768, 1024}, {390, 844}}) {
          int width = viewport[0];
          int height = viewport[1];
          page.setViewportSize(width, height);
          settleChatNavigation(page);
          assertThat(page.evaluate("document.documentElement.scrollWidth <= innerWidth"))
              .as("Horizontal overflow in %s theme at %dx%d", theme, width, height)
              .isEqualTo(true);
          var send =
              page.getByRole(
                  AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true));
          var sendBox = send.boundingBox();
          var speakBox = ptt.boundingBox();
          assertThat(Math.abs(sendBox.y + sendBox.height / 2 - speakBox.y - speakBox.height / 2))
              .as("Send and Speak stay on the same row at %dpx", width)
              .isLessThan(2);
          assertThat(sendBox.x).isGreaterThan(speakBox.x);
          if (screenshotDir != null) {
            page.screenshot(
                new Page.ScreenshotOptions()
                    .setPath(screenshotDir.resolve("voice-chat-" + width + "-" + theme + ".png"))
                    .setFullPage(true));
          }
        }
      }
    }
  }

  private void installBrowserAudioStubs(Page page) {
    page.addInitScript(
        """
        window.__playedAudioCount = 0;
        window.__blockAutoplay = false;
        const fakeTrack = { stop: () => {} };
        const fakeStream = { getTracks: () => [fakeTrack] };
        Object.defineProperty(navigator, 'mediaDevices', {
          configurable: true,
          value: { getUserMedia: async () => fakeStream },
        });
        window.MediaRecorder = class {
          static isTypeSupported(mime) {
            return mime === 'audio/wav';
          }
          constructor(stream, options = {}) {
            this.stream = stream;
            this.mimeType = options.mimeType || 'audio/wav';
            this.state = 'inactive';
            this.ondataavailable = null;
            this.onstop = null;
          }
          start() {
            this.state = 'recording';
          }
          stop() {
            if (this.state !== 'recording') return;
            this.state = 'inactive';
            const wav = new Uint8Array(64);
            wav.set([82, 73, 70, 70], 0);
            wav.set([87, 65, 86, 69], 8);
            const blob = new Blob([wav], { type: 'audio/wav' });
            this.ondataavailable?.({ data: blob });
            Promise.resolve().then(() => this.onstop?.());
          }
        };
        const nativePlay = window.HTMLAudioElement.prototype.play;
        window.HTMLAudioElement.prototype.play = function () {
          window.__lastAudio = this;
          if (window.__nativePlayback) return nativePlay.call(this);
          if (window.__blockAutoplay) {
            return Promise.reject(new DOMException('Autoplay blocked', 'NotAllowedError'));
          }
          window.__playedAudioCount += 1;
          setTimeout(() => this.onended?.(), 20);
          return Promise.resolve();
        };
        """);
  }

  private void signInDisposableAdmin(Page page) {
    page.navigate("http://127.0.0.1:" + port + "/login");
    page.locator("input[name=username]").fill(login);
    page.locator("input[name=password]").fill("BrowserVoiceUser-456");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
    page.waitForURL("**/chat");
    page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
  }

  private void settleChatNavigation(Page page) {
    page.waitForFunction(
        """
        () => {
          const menu = document.querySelector('.navbar-menu');
          const animations = document.getAnimations().every(a => a.playState !== 'running');
          if (!animations) return false;
          if (!menu || window.innerWidth > 1024) return true;
          const bounds = menu.getBoundingClientRect();
          return menu.classList.contains('is-active') ? Math.abs(bounds.left) < .5 : bounds.right <= .5;
        }
        """);
  }

  private static void awaitFixture(CountDownLatch signal) {
    try {
      if (!signal.await(12, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Browser did not release the speech fixture");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Speech fixture interrupted", exception);
    }
  }

  static final class VoiceFixtureState {
    final AtomicReference<String> transcript =
        new AtomicReference<>("Enciende la lámpara del salón");
    final AtomicBoolean toolExecuted = new AtomicBoolean(false);
    final AtomicReference<CountDownLatch> synthesisFinish = new AtomicReference<>();
    final AtomicBoolean synthesisCancelled = new AtomicBoolean(false);
    final AtomicReference<CountDownLatch> recognitionFinish = new AtomicReference<>();
    final AtomicReference<CountDownLatch> chatFinish = new AtomicReference<>();
    final AtomicReference<CountDownLatch> chatStarted = new AtomicReference<>();
    final AtomicBoolean chatInterrupted = new AtomicBoolean(false);
  }

  private ChatModel browserVoiceChatModel() {
    VoiceFixtureState state = this.fixtureState;
    return new ChatModel() {
      private final ChatOptions defaultOptions = ToolCallingChatOptions.builder().build();

      @Override
      public ChatResponse call(Prompt prompt) {
        if (prompt.getLastUserOrToolResponseMessage() instanceof ToolResponseMessage) {
          return new ChatResponse(
              List.of(
                  new Generation(
                      new AssistantMessage(
                          "Esta acción requiere tu autorización en la pantalla."))));
        }
        String input = prompt.getUserMessage().getText().lines().findFirst().orElse("");
        CountDownLatch started = state.chatStarted.getAndSet(null);
        if (started != null) {
          started.countDown();
        }
        CountDownLatch finish = state.chatFinish.getAndSet(null);
        if (finish != null) {
          try {
            if (!finish.await(12, TimeUnit.SECONDS)) {
              throw new IllegalStateException("Browser did not release the chat fixture");
            }
          } catch (InterruptedException interrupted) {
            state.chatInterrupted.set(true);
            Thread.currentThread().interrupt();
            throw new RuntimeException("Chat fixture interrupted", interrupted);
          }
        }
        if (input.contains("toggle_device")) {
          String toolName =
              ZalavaToolCallbackNames.forTool("browser-voice-devices", "toggle_device");
          AssistantMessage.ToolCall call =
              new AssistantMessage.ToolCall("browser-voice-tool-1", "function", toolName, "{}");
          return new ChatResponse(
              List.of(new Generation(AssistantMessage.builder().toolCalls(List.of(call)).build())));
        }
        return new ChatResponse(
            List.of(
                new Generation(
                    new AssistantMessage(
                        "He encendido la luz del salón (`light.living_room_lamp`)."))));
      }

      @Override
      public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.just(call(prompt));
      }

      @Override
      public ChatOptions getOptions() {
        return defaultOptions;
      }
    };
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class BrowserVoiceConfiguration {

    @Bean
    VoiceFixtureState voiceFixtureState() {
      return new VoiceFixtureState();
    }

    @Bean
    ZalavaModule browserVoiceFixtureModule(VoiceFixtureState state) {
      ZalavaProvider deviceProvider =
          new ZalavaProvider() {
            @Override
            public ProviderDescriptor descriptor() {
              return new ProviderDescriptor(
                  "browser-voice-devices",
                  "browser-voice-fixture",
                  "devices",
                  "Fixture Devices",
                  "Confirmation-protected fixture device provider",
                  "1.0.0",
                  ProviderCapabilities.toolsOnly(),
                  List.of(),
                  Map.of());
            }

            @Override
            public ProviderCapabilities capabilities() {
              return ProviderCapabilities.toolsOnly();
            }

            @Override
            public List<ZalavaToolDescriptor> listTools() {
              return List.of(
                  new ZalavaToolDescriptor(
                      "toggle_device",
                      "Requires approval before toggling.",
                      true,
                      List.of(),
                      Map.of("type", "object")));
            }

            @Override
            public ZalavaOperationResult callTool(
                String toolName, Map<String, Object> argumentValues, InvocationContext context) {
              state.toolExecuted.set(true);
              return ZalavaOperationResult.success(Map.of("toggled", true));
            }
          };

      return new ZalavaModule() {
        @Override
        public ModuleDescriptor descriptor() {
          return new ModuleDescriptor(
              "browser-voice-fixture", "1.0.0", "Browser Voice Fixture", "Fixture module");
        }

        @Override
        public List<ProviderFactory> providerFactories() {
          return List.of(
              new ProviderFactory() {
                @Override
                public ProviderFactoryDescriptor descriptor() {
                  return new ProviderFactoryDescriptor(
                      "browser-voice-devices-factory",
                      "browser-voice-fixture",
                      "devices",
                      "Fixture Devices",
                      "Fixture devices");
                }

                @Override
                public List<ZalavaProvider> createProviders(ProviderFactoryContext context) {
                  return List.of(deviceProvider);
                }
              });
        }

        @Override
        public List<ZalavaServiceFactory<?>> serviceFactories() {
          return List.of(
              new ZalavaServiceFactory<SpeechRecognition>() {
                @Override
                public ZalavaServiceDescriptor descriptor() {
                  return new ZalavaServiceDescriptor(
                      SpeechRecognition.CONTRACT.serviceId(),
                      "browser-voice-fixture",
                      SpeechRecognition.CONTRACT.contractVersion());
                }

                @Override
                public ZalavaServiceContract<SpeechRecognition> contract() {
                  return SpeechRecognition.CONTRACT;
                }

                @Override
                public SpeechRecognition create(ZalavaServiceFactoryContext context) {
                  return new SpeechRecognition() {
                    @Override
                    public SpeechCapabilities capabilities() {
                      return new SpeechCapabilities(Set.of(WAV_16K), false, 64_000);
                    }

                    @Override
                    public RecognitionSession open(Request request) {
                      return new RecognitionSession() {
                        @Override
                        public void acceptChunk(byte[] chunk) {}

                        @Override
                        public Transcript endInput() {
                          CountDownLatch finish = state.recognitionFinish.getAndSet(null);
                          if (finish != null) {
                            awaitFixture(finish);
                          }
                          return new Transcript(state.transcript.get());
                        }

                        @Override
                        public void cancel() {}

                        @Override
                        public void close() {}
                      };
                    }
                  };
                }
              },
              new ZalavaServiceFactory<SpeechSynthesis>() {
                @Override
                public ZalavaServiceDescriptor descriptor() {
                  return new ZalavaServiceDescriptor(
                      SpeechSynthesis.CONTRACT.serviceId(),
                      "browser-voice-fixture",
                      SpeechSynthesis.CONTRACT.contractVersion());
                }

                @Override
                public ZalavaServiceContract<SpeechSynthesis> contract() {
                  return SpeechSynthesis.CONTRACT;
                }

                @Override
                public SpeechSynthesis create(ZalavaServiceFactoryContext context) {
                  return new SpeechSynthesis() {
                    @Override
                    public SpeechCapabilities capabilities() {
                      return new SpeechCapabilities(Set.of(MP3_24K), true, 64_000);
                    }

                    @Override
                    public SynthesisSession open(Request request) {
                      CountDownLatch finish = state.synthesisFinish.getAndSet(null);
                      return new SynthesisSession() {
                        private static final int FRAME_BYTES = 192;
                        private static final int FIRST_CHUNK_BYTES = FRAME_BYTES * 125;
                        private final byte[] audio = silentMp3Frames(finish == null ? 10 : 150);
                        private int chunks;

                        private static byte[] silentMp3Frames(int frames) {
                          // MPEG-2 Layer III, 24 kHz mono, 64 kbps. Zeroed side info and payload
                          // encode silent frames without an index or a declared stream length.
                          byte[] audio = new byte[frames * FRAME_BYTES];
                          for (int offset = 0; offset < audio.length; offset += FRAME_BYTES) {
                            audio[offset] = (byte) 0xff;
                            audio[offset + 1] = (byte) 0xf3;
                            audio[offset + 2] = (byte) 0x84;
                            audio[offset + 3] = (byte) 0xc4;
                          }
                          return audio;
                        }

                        @Override
                        public byte[] nextChunk() {
                          return switch (chunks++) {
                            case 0 ->
                                finish == null ? audio : Arrays.copyOf(audio, FIRST_CHUNK_BYTES);
                            case 1 -> finish == null ? null : finishAudio();
                            default -> null;
                          };
                        }

                        private byte[] finishAudio() {
                          awaitFixture(finish);
                          return Arrays.copyOfRange(audio, FIRST_CHUNK_BYTES, audio.length);
                        }

                        @Override
                        public Completion awaitCompletion() {
                          return new Completion(MP3_24K.key(), audio.length);
                        }

                        @Override
                        public void cancel() {
                          state.synthesisCancelled.set(true);
                          if (finish != null) finish.countDown();
                        }

                        @Override
                        public void close() {}
                      };
                    }
                  };
                }
              });
        }
      };
    }
  }
}
