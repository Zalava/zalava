package org.zalava.assistant.voice.household.adapter.out.springai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.assistant.agent.application.ModelBoundary;
import org.zalava.assistant.models.configuration.application.port.in.ModelGenerationSource;
import org.zalava.assistant.voice.domain.VoiceChannelSettings;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor.Outcome;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor.ToolExecution;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator.RoomPrincipal;
import org.zalava.assistant.voice.household.application.HouseholdVoice.Language;
import org.zalava.assistant.voice.household.application.RoomTurnWindow;
import org.zalava.assistant.voice.household.application.port.out.HouseholdConversation.Request;
import org.zalava.assistant.voice.household.domain.HouseholdCredential;
import org.zalava.assistant.voice.household.domain.HouseholdScope;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Status;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ToolGrant;
import org.zalava.capabilities.discovery.adapter.out.springai.ZalavaToolCallbackNames;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;
import reactor.core.publisher.Flux;

class SpringAiHouseholdConversationTest {
  private static final String SECRET = "super-secret-token-xyz";

  @Test
  void usesStatelessClientRedactsSecretsFormatsSpeechAndEnforcesToolLimit() {
    UUID binding = UUID.randomUUID();
    var provider = mock(ZalavaProvider.class);
    when(provider.descriptor())
        .thenReturn(
            new ProviderDescriptor(
                "items",
                "items-mod",
                "items",
                "Items",
                "Shared items",
                "1.0",
                ProviderCapabilities.toolsOnly(),
                List.of("household"),
                Map.of("list", "household")));
    when(provider.capabilities()).thenReturn(ProviderCapabilities.toolsOnly());
    when(provider.usageGuidance()).thenReturn(Optional.of("Call list_items\tbefore   acting."));
    when(provider.listTools())
        .thenReturn(
            List.of(
                new ZalavaToolDescriptor(
                    "list_items",
                    "List items",
                    false,
                    List.of(),
                    Map.of("type", "object", "properties", Map.of()))));

    var runtime = mock(RuntimeQueries.class);
    when(runtime.withBoundProvider(eq("items"), any()))
        .thenAnswer(
            inv -> {
              BiFunction<UUID, ZalavaProvider, Object> fn = inv.getArgument(1);
              return Optional.ofNullable(fn.apply(binding, provider));
            });

    var grant = new ToolGrant("items", binding, "list_items", false);
    var mismatchedGrant = new ToolGrant("items", UUID.randomUUID(), "list_items", false);
    var scope = new HouseholdScope("living", 1, Status.ACTIVE, List.of(), true, List.of(grant));
    var principal = principal(scope);

    var toolInvocations = new AtomicInteger();
    var actions =
        new HouseholdActionExecutor(
            room ->
                Optional.of(
                    new HouseholdActionExecutor.ScopeLease() {
                      public HouseholdScope value() {
                        return scope;
                      }

                      public void close() {}
                    }),
            new HouseholdActionExecutor.Operations() {
              @Override
              public Outcome invoke(
                  RoomPrincipal p,
                  String providerId,
                  String operation,
                  Map<String, Object> args,
                  Predicate<UUID> authorized) {
                return Outcome.DENIED;
              }

              @Override
              public ToolExecution invokeTool(
                  RoomPrincipal p,
                  String providerId,
                  String operation,
                  Map<String, Object> args,
                  BiPredicate<UUID, Boolean> authorized) {
                int call = toolInvocations.incrementAndGet();
                if (call == 1) {
                  return new ToolExecution(Outcome.EXECUTED, "milk " + SECRET);
                }
                if (call == 2) {
                  return new ToolExecution(Outcome.FAILED, "boom");
                }
                if (call == 3) {
                  return ToolExecution.unknown();
                }
                return ToolExecution.denied();
              }
            });

    AtomicReference<String> seenSystem = new AtomicReference<>();
    AtomicInteger modelRound = new AtomicInteger();
    List<String> toolResponses = new ArrayList<>();
    ChatModel statelessModel =
        new ChatModel() {
          private final ChatOptions opts = ToolCallingChatOptions.builder().build();

          @Override
          public ChatResponse call(Prompt prompt) {
            seenSystem.set(prompt.getSystemMessage().getText());
            if (prompt.getLastUserOrToolResponseMessage() instanceof ToolResponseMessage tr) {
              toolResponses.add(tr.getResponses().getFirst().responseData());
            }
            int round = modelRound.incrementAndGet();
            if (round <= 9) {
              String name = ZalavaToolCallbackNames.forTool("items", "list_items");
              var call = new AssistantMessage.ToolCall("c" + round, "function", name, "{}");
              return new ChatResponse(
                  List.of(
                      new Generation(AssistantMessage.builder().toolCalls(List.of(call)).build())));
            }
            return new ChatResponse(
                List.of(new Generation(new AssistantMessage("Tienes leche. " + SECRET))));
          }

          @Override
          public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
          }

          @Override
          public ChatOptions getOptions() {
            return opts;
          }
        };

    ChatClient personalUnused = mock(ChatClient.class);
    ChatClient statelessClient = ChatClient.builder(statelessModel).build();
    ModelGenerationSource<ChatClient> generations =
        () ->
            new ModelGenerationSource.Session<>() {
              @Override
              public ChatClient client() {
                return personalUnused;
              }

              @Override
              public ChatClient statelessClient() {
                return statelessClient;
              }

              @Override
              public boolean toolCallingEnabled() {
                return true;
              }

              @Override
              public void close() {}
            };

    var window = new RoomTurnWindow();
    window.record("living", 1, "Hola", "Hola. Te escucho.");
    var conversation =
        new SpringAiHouseholdConversation(
            generations,
            () -> true,
            runtime,
            actions,
            new ModelBoundary(16_384, SECRET),
            new VoiceChannelSettings(1024, 1024, Duration.ofSeconds(5), Duration.ofSeconds(5), 240),
            window);

    assertThat(conversation.ready()).isTrue();
    String reply = conversation.reply(new Request(principal, scope, "¿Qué falta?", Language.ES));
    assertThat(reply).contains("Tienes leche.").doesNotContain(SECRET);
    assertThat(seenSystem.get())
        .contains("shared household room (living)")
        .contains("Spanish")
        .contains("Call list_items before acting.");
    assertThat(toolInvocations).hasValue(8);
    assertThat(toolResponses)
        .anySatisfy(r -> assertThat(r).contains("not allowed from this room"))
        .anySatisfy(r -> assertThat(r).contains("could not be confirmed"))
        .last()
        .asString()
        .contains("Tool call limit reached");

    // Mismatched binding skips tool registration cleanly.
    var mismatchedScope =
        new HouseholdScope("living", 1, Status.ACTIVE, List.of(), false, List.of(mismatchedGrant));
    modelRound.set(10);
    String noToolsReply =
        conversation.reply(new Request(principal, mismatchedScope, "anything", Language.EN));
    assertThat(noToolsReply).isNotBlank();
    assertThat(seenSystem.get())
        .contains("English")
        .contains("Only handle requests covered by the available room tools");
  }

  private static RoomPrincipal principal(HouseholdScope scope) {
    var issued = HouseholdCredential.issue(new SecureRandom());
    var auth =
        new HouseholdAuthenticator(
            room ->
                Optional.of(
                    new HouseholdAuthenticator.CredentialLease() {
                      public HouseholdScope scope() {
                        return scope;
                      }

                      public HouseholdCredential credential() {
                        return issued.verifier();
                      }

                      public void close() {}
                    }));
    return auth.authenticate(scope.roomId(), issued.token()).orElseThrow();
  }
}
