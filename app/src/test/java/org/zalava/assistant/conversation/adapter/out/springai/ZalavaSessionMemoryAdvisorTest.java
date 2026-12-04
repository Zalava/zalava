package org.zalava.assistant.conversation.adapter.out.springai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.zalava.assistant.agent.AgentRunContext;
import org.zalava.assistant.agent.application.port.out.AgentModelInput;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

class ZalavaSessionMemoryAdvisorTest {

  private static final String SESSION_ID = "conv";

  private static SessionService newSessionService() {
    return DefaultSessionService.builder()
        .sessionRepository(InMemorySessionRepository.builder().build())
        .allowSystemMessages(true)
        .build();
  }

  @Test
  void builderDefaultsMatchFrameworkMemoryPrecedence() {
    ZalavaSessionMemoryAdvisor advisor =
        ZalavaSessionMemoryAdvisor.builder(newSessionService()).build();

    assertThat(advisor.getOrder()).isEqualTo(SessionMemoryAdvisor.DEFAULT_ORDER);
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

  private static ChatClientRequest request(Message... messages) {
    return ChatClientRequest.builder()
        .prompt(new Prompt(List.of(messages)))
        .context(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, SESSION_ID)
        .build();
  }
}
