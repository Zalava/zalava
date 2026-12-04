package org.zalava.assistant.conversation.adapter.out.springai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.EventType;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionService;
import org.zalava.assistant.conversation.adapter.out.filesystem.FileSystemConversationStore;
import org.zalava.assistant.conversation.application.port.in.ActorConversations;
import org.zalava.assistant.conversation.application.port.in.ConversationRepository;
import org.zalava.assistant.conversation.domain.ActorConversationId;
import org.zalava.assistant.conversation.domain.ConversationMessage;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.Actor;

class ZalavaSessionRepositoryTest {

  @TempDir Path workspace;

  @Test
  void routesActorScopedSessionsOnlyThroughActorConversations() {
    ConversationRepository legacy = mock(ConversationRepository.class);
    ActorConversations actorConversations = mock(ActorConversations.class);
    Actor actor = new Actor(AccountId.newId());
    ConversationReference reference = ConversationReference.newReference();
    String id = new ActorConversationId(actor, reference).value();
    when(actorConversations.findByReference(actor, reference))
        .thenReturn(
            List.of(
                new ConversationMessage(
                    ConversationMessage.Role.USER, "private", List.of("notes.txt"), null),
                new ConversationMessage(
                    ConversationMessage.Role.ASSISTANT, "reply", List.of(), "run-42"),
                new ConversationMessage(ConversationMessage.Role.SYSTEM, "rules")));

    ZalavaSessionRepository repository = new ZalavaSessionRepository(legacy, actorConversations);

    List<SessionEvent> events = repository.findEvents(id, EventFilter.all());
    assertThat(events).hasSize(3);
    assertThat(events.get(0).getMessage()).isInstanceOf(UserMessage.class);
    assertThat(events.get(0).getMessage().getMetadata().get("zalava.attachmentNames"))
        .isEqualTo(List.of("notes.txt"));
    assertThat(events.get(1).getMessage()).isInstanceOf(AssistantMessage.class);
    assertThat(events.get(1).getMessage().getMetadata().get("zalava.runId")).isEqualTo("run-42");
    assertThat(events.get(2).getMessage()).isInstanceOf(SystemMessage.class);

    repository.appendEvent(
        SessionEvent.builder()
            .sessionId(id)
            .message(
                UserMessage.builder()
                    .text("again")
                    .metadata(Map.of("zalava.attachmentNames", List.of("a.pdf")))
                    .build())
            .build());
    verify(actorConversations)
        .appendAll(
            actor,
            reference,
            List.of(
                new ConversationMessage(
                    ConversationMessage.Role.USER, "again", List.of("a.pdf"), null)));

    repository.delete(id);
    verify(actorConversations).delete(actor, reference);
    verifyNoInteractions(legacy);
  }

  @Test
  void fallsBackToLegacyConversationRepositoryForNonActorIds() {
    ConversationRepository legacy = mock(ConversationRepository.class);
    ActorConversations actorConversations = mock(ActorConversations.class);
    ZalavaSessionRepository repository = new ZalavaSessionRepository(legacy, actorConversations);

    repository.appendEvent(
        SessionEvent.builder().sessionId("web").message(new UserMessage("hi")).build());
    repository.delete("web");

    verify(legacy)
        .appendAll("web", List.of(new ConversationMessage(ConversationMessage.Role.USER, "hi")));
    verify(legacy).deleteByConversationId("web");
  }

  @Test
  void dropsBlankAndToolMessagesAndNonMessageEvents() {
    ConversationRepository legacy = mock(ConversationRepository.class);
    ZalavaSessionRepository repository = new ZalavaSessionRepository(legacy);
    ToolResponseMessage toolMessage =
        ToolResponseMessage.builder()
            .responses(List.of(new ToolResponseMessage.ToolResponse("call-1", "tool", "{}")))
            .build();

    repository.appendEvent(
        SessionEvent.builder().sessionId("web").message(new UserMessage("   ")).build());
    repository.appendEvent(SessionEvent.builder().sessionId("web").message(toolMessage).build());
    repository.appendEvent(
        SessionEvent.builder().sessionId("web").type(EventType.of("CUSTOM")).build());

    verifyNoInteractions(legacy);
  }

  @Test
  void persistsFullHistoryAcrossRestartAndSupportsWindowedReadsAndOptimisticAppends() {
    FileSystemConversationStore store = new FileSystemConversationStore(workspace);
    ZalavaSessionRepository repository = new ZalavaSessionRepository(store);
    SessionService service =
        DefaultSessionService.builder()
            .sessionRepository(repository)
            .allowSystemMessages(true)
            .build();

    Session created =
        service.findOrCreate(
            CreateSessionRequest.builder().id("web").metadata(Map.of("channel", "web")).build());
    assertThat(created.id()).isEqualTo("web");
    assertThat(repository.findByMetadata("channel", "web")).singleElement().isEqualTo(created);
    assertThat(repository.findByMetadata("channel", "other")).isEmpty();

    service.appendMessage("web", new SystemMessage("rules"));
    service.appendMessage("web", new UserMessage("m1"));
    service.appendMessage("web", new AssistantMessage("a1"));
    service.appendMessage("web", new UserMessage("m2"));
    service.appendMessage("web", new AssistantMessage("a2"));

    assertThat(service.getEventVersion("web")).isEqualTo(5);
    assertThat(
            service.appendEvents(
                "web",
                List.of(
                    SessionEvent.builder()
                        .sessionId("web")
                        .message(new UserMessage("stale"))
                        .build()),
                4))
        .isFalse();
    assertThat(
            service.appendEvents(
                "web",
                List.of(
                    SessionEvent.builder().sessionId("web").message(new UserMessage("m3")).build()),
                5))
        .isTrue();

    // Windowed read via EventFilter.lastN keeps turn boundaries intact while retaining full history
    List<Message> windowed =
        service.getEvents("web", EventFilter.lastN(2)).stream()
            .map(SessionEvent::getMessage)
            .toList();
    assertThat(windowed).extracting(Message::getText).containsExactly("m2", "a2", "m3");
    assertThat(service.getMessages("web"))
        .extracting(Message::getText)
        .containsExactly("rules", "m1", "a1", "m2", "a2", "m3");

    // Reopen on a fresh repository instance (simulating restart)
    ZalavaSessionRepository reopened =
        new ZalavaSessionRepository(new FileSystemConversationStore(workspace));
    assertThat(reopened.findById("web")).isNotNull();
    assertThat(reopened.saveIfAbsent(Session.builder().id("web").createdAt(Instant.now()).build()))
        .isFalse();
    assertThat(reopened.findEvents("web", null))
        .extracting(e -> e.getMessage().getMessageType())
        .containsExactly(
            MessageType.SYSTEM,
            MessageType.USER,
            MessageType.ASSISTANT,
            MessageType.USER,
            MessageType.ASSISTANT,
            MessageType.USER);
  }

  @Test
  void saveAndDeleteExpiredSessionsManageSessionLifecycle() {
    FileSystemConversationStore store = new FileSystemConversationStore(workspace);
    ZalavaSessionRepository repository = new ZalavaSessionRepository(store);
    Instant now = Instant.parse("2026-12-04T12:00:00Z");

    Session expired =
        Session.builder()
            .id("expired")
            .createdAt(now.minusSeconds(120))
            .expiresAt(now.minusSeconds(10))
            .build();
    Session active =
        Session.builder()
            .id("active")
            .createdAt(now.minusSeconds(60))
            .expiresAt(now.plusSeconds(60))
            .build();
    repository.save(expired);
    repository.save(active);
    repository.appendEvent(
        SessionEvent.builder().sessionId("expired").message(new UserMessage("old")).build());
    repository.appendEvent(
        SessionEvent.builder().sessionId("active").message(new UserMessage("fresh")).build());

    int deleted = repository.deleteExpiredSessions(now);

    assertThat(deleted).isEqualTo(1);
    assertThat(repository.findById("expired")).isNull();
    assertThat(repository.findById("active")).isNotNull();
    assertThat(repository.findEvents("expired", EventFilter.all())).isEmpty();
    assertThat(repository.findEvents("active", EventFilter.all())).hasSize(1);
  }

  @Test
  void rejectsNullConversations() {
    assertThatThrownBy(() -> new ZalavaSessionRepository(null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
