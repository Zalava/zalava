package org.zalava.assistant.conversation.adapter.out.springai;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.zalava.assistant.agent.AgentRunContext;
import org.zalava.assistant.agent.application.port.out.AgentModelInput;
import org.zalava.assistant.conversation.adapter.out.filesystem.FileSystemConversationStore;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

class ZalavaSessionMemoryAdvisorTest {

  private static final String SESSION_ID = "conv";

  @TempDir Path workspace;

  private static SessionService newSessionService() {
    return DefaultSessionService.builder()
        .sessionRepository(InMemorySessionRepository.builder().build())
        .allowSystemMessages(true)
        .build();
  }

  @Test
  void builderDefaultsRunOuterToToolCallingAdvisor() {
    ZalavaSessionMemoryAdvisor advisor =
        ZalavaSessionMemoryAdvisor.builder(newSessionService()).build();

    assertThat(advisor.getOrder()).isEqualTo(ZalavaSessionMemoryAdvisor.DEFAULT_ORDER);
    assertThat(advisor.getOrder()).isLessThan(ToolCallingAdvisor.DEFAULT_ORDER);
  }

  @Test
  void beforeDeduplicatesHistoryAndOrdersSystemMessageFirst() {
    SessionService sessionService = newSessionService();
    sessionService.findOrCreate(CreateSessionRequest.builder().id(SESSION_ID).build());
    sessionService.appendMessage(SESSION_ID, new UserMessage("hello"));
    ZalavaSessionMemoryAdvisor advisor = ZalavaSessionMemoryAdvisor.builder(sessionService).build();

    ChatClientRequest processed =
        advisor.before(request(new UserMessage("world"), new SystemMessage("rules")), null);

    assertThat(processed.prompt().getInstructions())
        .extracting(Message::getText)
        .containsExactly("rules", "hello", "world");
    assertThat(sessionService.getMessages(SESSION_ID))
        .extracting(Message::getText)
        .containsExactly("hello", "world");
  }

  @Test
  void beforePersistsAuthoredInputAndAttachmentNamesWhileSendingModelTextToModel() {
    SessionService sessionService = newSessionService();
    ZalavaSessionMemoryAdvisor advisor = ZalavaSessionMemoryAdvisor.builder(sessionService).build();
    AgentModelInput input =
        new AgentModelInput(
            "Summarize this", "Summarize this\n[Attached file content]", List.of("report.pdf"));

    ChatClientRequest request =
        ChatClientRequest.builder()
            .prompt(new Prompt(List.of(new UserMessage(input.modelText()))))
            .context(
                Map.of(
                    SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY,
                    SESSION_ID,
                    AgentModelInput.ADVISOR_KEY,
                    input))
            .build();

    ChatClientRequest processed = advisor.before(request, null);

    assertThat(processed.prompt().getInstructions())
        .extracting(Message::getText)
        .containsExactly("Summarize this\n[Attached file content]");
    List<Message> stored = sessionService.getMessages(SESSION_ID);
    assertThat(stored).singleElement().extracting(Message::getText).isEqualTo("Summarize this");
    assertThat(stored.getFirst().getMetadata().get("zalava.attachmentNames"))
        .isEqualTo(List.of("report.pdf"));
  }

  @Test
  void afterAttachesRunIdToPersistedAssistantMessage() {
    SessionService sessionService = newSessionService();
    sessionService.findOrCreate(CreateSessionRequest.builder().id(SESSION_ID).build());
    ZalavaSessionMemoryAdvisor advisor = ZalavaSessionMemoryAdvisor.builder(sessionService).build();

    ChatClientResponse response =
        ChatClientResponse.builder()
            .chatResponse(new ChatResponse(List.of(new Generation(new AssistantMessage("answer")))))
            .context(
                Map.of(
                    SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY,
                    SESSION_ID,
                    AgentRunContext.KEY,
                    "run-123"))
            .build();

    advisor.after(response, null);

    List<Message> stored = sessionService.getMessages(SESSION_ID);
    assertThat(stored).singleElement().extracting(Message::getText).isEqualTo("answer");
    assertThat(stored.getFirst().getMetadata().get(AgentRunContext.KEY)).isEqualTo("run-123");
  }

  @Test
  void adviseStreamPersistsAuthoredUserInputAndRunTaggedAssistantOutput() {
    SessionService sessionService = newSessionService();
    ZalavaSessionMemoryAdvisor advisor =
        ZalavaSessionMemoryAdvisor.builder(sessionService)
            .scheduler(Schedulers.immediate())
            .build();
    AgentModelInput input = new AgentModelInput("authored", "expanded", List.of());
    ChatClientRequest request =
        ChatClientRequest.builder()
            .prompt(new Prompt(List.of(new SystemMessage("rules"), new UserMessage("expanded"))))
            .context(
                Map.of(
                    SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY,
                    SESSION_ID,
                    AgentModelInput.ADVISOR_KEY,
                    input))
            .build();
    ChatClientResponse streamed =
        ChatClientResponse.builder()
            .chatResponse(
                new ChatResponse(List.of(new Generation(new AssistantMessage("streamed-answer")))))
            .context(
                Map.of(
                    SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY,
                    SESSION_ID,
                    AgentRunContext.KEY,
                    "run-stream"))
            .build();
    StreamAdvisorChain chain =
        new StreamAdvisorChain() {
          @Override
          public Flux<ChatClientResponse> nextStream(ChatClientRequest req) {
            return Flux.just(streamed);
          }

          @Override
          public List<StreamAdvisor> getStreamAdvisors() {
            return List.of();
          }

          @Override
          public StreamAdvisorChain copy(StreamAdvisor next) {
            return this;
          }
        };

    List<ChatClientResponse> emitted = advisor.adviseStream(request, chain).collectList().block();

    assertThat(emitted).containsExactly(streamed);
    List<Message> stored = sessionService.getMessages(SESSION_ID);
    assertThat(stored).extracting(Message::getText).containsExactly("authored", "streamed-answer");
    assertThat(stored.getLast().getMetadata().get(AgentRunContext.KEY)).isEqualTo("run-stream");
  }

  @Test
  void maxMessagesWindowsPromptHistoryWhileKeepingFullSessionLog() {
    SessionService sessionService = newSessionService();
    sessionService.findOrCreate(CreateSessionRequest.builder().id(SESSION_ID).build());
    sessionService.appendMessage(SESSION_ID, new UserMessage("m1"));
    sessionService.appendMessage(SESSION_ID, new AssistantMessage("a1"));
    sessionService.appendMessage(SESSION_ID, new UserMessage("m2"));
    sessionService.appendMessage(SESSION_ID, new AssistantMessage("a2"));
    ZalavaSessionMemoryAdvisor advisor =
        ZalavaSessionMemoryAdvisor.builder(sessionService).maxMessages(2).build();

    ChatClientRequest processed = advisor.before(request(new UserMessage("m3")), null);

    assertThat(processed.prompt().getInstructions())
        .extracting(Message::getText)
        .containsExactly("m2", "a2", "m3");
    assertThat(sessionService.getMessages(SESSION_ID))
        .extracting(Message::getText)
        .containsExactly("m1", "a1", "m2", "a2", "m3");
  }

  @Test
  void multiRoundCallPreservesInTurnToolHistoryAndPersistsOnlyUserFacingTurns() {
    runMultiRoundToolLoop(false);
  }

  @Test
  void multiRoundStreamPreservesInTurnToolHistoryAndPersistsOnlyUserFacingTurns() {
    runMultiRoundToolLoop(true);
  }

  private void runMultiRoundToolLoop(boolean streaming) {
    SessionService sessionService =
        DefaultSessionService.builder()
            .sessionRepository(
                new ZalavaSessionRepository(new FileSystemConversationStore(workspace)))
            .allowSystemMessages(true)
            .build();
    ZalavaSessionMemoryAdvisor advisor =
        ZalavaSessionMemoryAdvisor.builder(sessionService)
            .scheduler(Schedulers.immediate())
            .build();
    List<List<Message>> recordedPrompts = new ArrayList<>();
    AtomicInteger round = new AtomicInteger();
    ChatModel model =
        new ChatModel() {
          @Override
          public ChatOptions getOptions() {
            return ToolCallingChatOptions.builder().build();
          }

          @Override
          public ChatResponse call(Prompt prompt) {
            recordedPrompts.add(List.copyOf(prompt.getInstructions()));
            return nextResponse(round.incrementAndGet());
          }

          @Override
          public Flux<ChatResponse> stream(Prompt prompt) {
            recordedPrompts.add(List.copyOf(prompt.getInstructions()));
            int current = round.incrementAndGet();
            if (current == 1 || current == 2) {
              return Flux.just(nextResponse(current));
            }
            return Flux.just(
                new ChatResponse(List.of(new Generation(new AssistantMessage("Final ")))),
                new ChatResponse(List.of(new Generation(new AssistantMessage("answer")))));
          }
        };
    var lookupTool =
        FunctionToolCallback.<Map<String, Object>, String>builder(
                "lookup_tool", (args, ctx) -> "result-" + args.get("step"))
            .description("Returns deterministic step result")
            .inputType(Map.class)
            .build();
    AgentModelInput input =
        new AgentModelInput(
            "Check items", "Check items\n[Attached file content]", List.of("notes.txt"));
    String sessionId = streaming ? "stream-session" : "call-session";
    String runId = streaming ? "run-stream-loop" : "run-call-loop";

    ChatClient client = ChatClient.builder(model).defaultAdvisors(advisor).build();
    var spec =
        client
            .prompt(input.modelText())
            .system("system-rules")
            .tools(lookupTool)
            .advisors(
                a -> {
                  a.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, sessionId);
                  a.param(AgentModelInput.ADVISOR_KEY, input);
                  a.param(AgentRunContext.KEY, runId);
                });

    String answer;
    if (streaming) {
      StringBuilder combined = new StringBuilder();
      spec.stream()
          .chatResponse()
          .toIterable()
          .forEach(
              response -> {
                if (response != null
                    && response.getResult() != null
                    && response.getResult().getOutput() != null
                    && response.getResult().getOutput().getText() != null) {
                  combined.append(response.getResult().getOutput().getText());
                }
              });
      answer = combined.toString();
    } else {
      answer = spec.call().content();
    }

    assertThat(answer).isEqualTo("Final answer");
    assertThat(recordedPrompts).hasSize(3);

    // Round 1: system + expanded modelText user message
    assertThat(recordedPrompts.get(0))
        .extracting(Message::getMessageType)
        .containsExactly(MessageType.SYSTEM, MessageType.USER);
    assertThat(recordedPrompts.get(0).get(1).getText()).isEqualTo(input.modelText());

    // Round 2: retains modelText + AssistantMessage(call-1) + ToolResponseMessage(call-1)
    assertThat(recordedPrompts.get(1))
        .extracting(Message::getMessageType)
        .containsExactly(
            MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL);
    assertThat(recordedPrompts.get(1).get(1).getText()).isEqualTo(input.modelText());
    assertThat(((AssistantMessage) recordedPrompts.get(1).get(2)).getToolCalls())
        .extracting(AssistantMessage.ToolCall::id)
        .containsExactly("call-1");
    assertThat(((ToolResponseMessage) recordedPrompts.get(1).get(3)).getResponses())
        .extracting(ToolResponseMessage.ToolResponse::id)
        .containsExactly("call-1");

    // Round 3: retains both tool call/response pairs in order
    assertThat(recordedPrompts.get(2))
        .extracting(Message::getMessageType)
        .containsExactly(
            MessageType.SYSTEM,
            MessageType.USER,
            MessageType.ASSISTANT,
            MessageType.TOOL,
            MessageType.ASSISTANT,
            MessageType.TOOL);
    assertThat(recordedPrompts.get(2).get(1).getText()).isEqualTo(input.modelText());
    assertThat(((AssistantMessage) recordedPrompts.get(2).get(2)).getToolCalls())
        .extracting(AssistantMessage.ToolCall::id)
        .containsExactly("call-1");
    assertThat(((ToolResponseMessage) recordedPrompts.get(2).get(3)).getResponses())
        .extracting(ToolResponseMessage.ToolResponse::id)
        .containsExactly("call-1");
    assertThat(((AssistantMessage) recordedPrompts.get(2).get(4)).getToolCalls())
        .extracting(AssistantMessage.ToolCall::id)
        .containsExactly("call-2");
    assertThat(((ToolResponseMessage) recordedPrompts.get(2).get(5)).getResponses())
        .extracting(ToolResponseMessage.ToolResponse::id)
        .containsExactly("call-2");

    // Persisted session log contains only authored user input + final assistant reply
    List<Message> stored = sessionService.getMessages(sessionId);
    assertThat(stored).hasSize(2);
    assertThat(stored.get(0)).isInstanceOf(UserMessage.class);
    assertThat(stored.get(0).getText()).isEqualTo("Check items");
    assertThat(stored.get(0).getMetadata().get("zalava.attachmentNames"))
        .isEqualTo(List.of("notes.txt"));
    assertThat(stored.get(1)).isInstanceOf(AssistantMessage.class);
    assertThat(stored.get(1).getText()).isEqualTo("Final answer");
    assertThat(stored.get(1).getMetadata().get(AgentRunContext.KEY)).isEqualTo(runId);
  }

  private static ChatResponse nextResponse(int round) {
    if (round == 1) {
      return new ChatResponse(
          List.of(
              new Generation(
                  AssistantMessage.builder()
                      .content("")
                      .toolCalls(
                          List.of(
                              new AssistantMessage.ToolCall(
                                  "call-1", "function", "lookup_tool", "{\"step\":1}")))
                      .build())));
    }
    if (round == 2) {
      return new ChatResponse(
          List.of(
              new Generation(
                  AssistantMessage.builder()
                      .content("")
                      .toolCalls(
                          List.of(
                              new AssistantMessage.ToolCall(
                                  "call-2", "function", "lookup_tool", "{\"step\":2}")))
                      .build())));
    }
    return new ChatResponse(List.of(new Generation(new AssistantMessage("Final answer"))));
  }

  private static ChatClientRequest request(Message... messages) {
    return ChatClientRequest.builder()
        .prompt(new Prompt(List.of(messages)))
        .context(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, SESSION_ID)
        .build();
  }
}
