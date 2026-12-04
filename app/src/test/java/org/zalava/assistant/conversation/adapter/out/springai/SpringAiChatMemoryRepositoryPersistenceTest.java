package org.zalava.assistant.conversation.adapter.out.springai;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionService;
import org.zalava.assistant.conversation.adapter.out.filesystem.FileSystemConversationStore;
import org.zalava.assistant.conversation.application.port.in.ConversationRepository;
import org.zalava.assistant.conversation.domain.ConversationMessage;

class SpringAiChatMemoryRepositoryPersistenceTest {

  @TempDir Path workspace;

  @Test
  void fullHistoryIsRetainedWhileTheReadViewIsWindowed() {
    FileSystemConversationStore store = new FileSystemConversationStore(workspace);
    ZalavaSessionRepository repository = new ZalavaSessionRepository(store);
    SessionService service = sessionService(repository);
    service.findOrCreate(CreateSessionRequest.builder().id("web").build());

    for (String text : List.of("m1", "m2", "m3", "m4", "m5")) {
      service.appendMessage("web", new UserMessage(text));
    }

    assertThat(texts(windowed(service, "web", 3))).containsExactly("m3", "m4", "m5");
    assertThat(texts(service.getMessages("web"))).containsExactly("m1", "m2", "m3", "m4", "m5");
  }

  @Test
  void restartReconstructsTheSameWindowFromPersistedHistory() {
    ZalavaSessionRepository repository =
        new ZalavaSessionRepository(new FileSystemConversationStore(workspace));
    SessionService service = sessionService(repository);
    service.findOrCreate(CreateSessionRequest.builder().id("web").build());
    for (String text : List.of("m1", "m2", "m3", "m4")) {
      service.appendMessage("web", new UserMessage(text));
    }
    List<String> beforeRestart = texts(windowed(service, "web", 3));

    ZalavaSessionRepository reopened =
        new ZalavaSessionRepository(new FileSystemConversationStore(workspace));
    SessionService reopenedService = sessionService(reopened);

    assertThat(texts(windowed(reopenedService, "web", 3))).isEqualTo(beforeRestart);
    assertThat(texts(reopenedService.getMessages("web"))).containsExactly("m1", "m2", "m3", "m4");
  }

  @Test
  void persistedTextTurnsReloadInConversationOrder() {
    ZalavaSessionRepository repository =
        new ZalavaSessionRepository(new FileSystemConversationStore(workspace));
    SessionService service = sessionService(repository);
    service.findOrCreate(CreateSessionRequest.builder().id("web").build());
    service.appendMessage("web", new UserMessage("question-1"));
    service.appendMessage("web", new AssistantMessage("answer-1"));
    service.appendMessage("web", new UserMessage("question-2"));
    service.appendMessage("web", new AssistantMessage("answer-2"));

    List<Message> reloaded =
        sessionService(new ZalavaSessionRepository(new FileSystemConversationStore(workspace)))
            .getMessages("web");

    assertThat(reloaded)
        .extracting(Message::getMessageType)
        .containsExactly(
            MessageType.USER, MessageType.ASSISTANT, MessageType.USER, MessageType.ASSISTANT);
    assertThat(texts(reloaded)).containsExactly("question-1", "answer-1", "question-2", "answer-2");
  }

  @Test
  void deleteActsAsTheRollbackBoundaryForTheRetainedHistory() {
    ZalavaSessionRepository repository =
        new ZalavaSessionRepository(new FileSystemConversationStore(workspace));
    SessionService service = sessionService(repository);
    service.findOrCreate(CreateSessionRequest.builder().id("web").build());
    service.appendMessage("web", new UserMessage("m1"));
    service.appendMessage("web", new UserMessage("m2"));
    service.appendMessage("web", new UserMessage("m3"));

    service.delete("web");

    assertThat(repository.findEvents("web", EventFilter.all())).isEmpty();
    assertThat(repository.findById("web")).isNull();
  }

  @Test
  void concurrentAppendsAreForwardedAndAllReload() throws Exception {
    ConcurrentConversationRepository conversations = new ConcurrentConversationRepository();
    ZalavaSessionRepository repository = new ZalavaSessionRepository(conversations);
    SessionService service = sessionService(repository);
    service.findOrCreate(CreateSessionRequest.builder().id("web").build());
    int appends = 64;
    ExecutorService executor = Executors.newFixedThreadPool(8);
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch done = new CountDownLatch(appends);
    try {
      for (int i = 0; i < appends; i++) {
        int index = i;
        executor.execute(
            () -> {
              try {
                start.await();
                service.appendMessage("web", new UserMessage("m" + index));
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
              } finally {
                done.countDown();
              }
            });
      }
      start.countDown();
      assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
    } finally {
      executor.shutdownNow();
    }

    assertThat(service.getMessages("web")).hasSize(appends);
  }

  private static SessionService sessionService(ZalavaSessionRepository repository) {
    return DefaultSessionService.builder()
        .sessionRepository(repository)
        .allowSystemMessages(true)
        .build();
  }

  private static List<Message> windowed(SessionService service, String sessionId, int maxMessages) {
    return service.getEvents(sessionId, EventFilter.lastN(maxMessages)).stream()
        .filter(SessionEvent::hasMessage)
        .map(SessionEvent::getMessage)
        .toList();
  }

  private static List<String> texts(List<Message> messages) {
    return messages.stream().map(Message::getText).toList();
  }

  private static final class ConcurrentConversationRepository implements ConversationRepository {

    private final Map<String, List<ConversationMessage>> store = new ConcurrentHashMap<>();

    @Override
    public List<String> findConversationIds() {
      return List.copyOf(store.keySet());
    }

    @Override
    public List<ConversationMessage> findByConversationId(String conversationId) {
      return List.copyOf(store.getOrDefault(conversationId, List.of()));
    }

    @Override
    public void appendAll(String conversationId, List<ConversationMessage> messages) {
      store
          .computeIfAbsent(conversationId, ignored -> new CopyOnWriteArrayList<>())
          .addAll(messages);
    }

    @Override
    public void saveAll(String conversationId, List<ConversationMessage> messages) {
      store.put(conversationId, new CopyOnWriteArrayList<>(messages));
    }

    @Override
    public void deleteByConversationId(String conversationId) {
      store.remove(conversationId);
    }
  }
}
