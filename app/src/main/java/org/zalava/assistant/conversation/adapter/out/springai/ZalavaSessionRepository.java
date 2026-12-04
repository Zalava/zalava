package org.zalava.assistant.conversation.adapter.out.springai;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.EventType;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionRepository;
import org.springframework.util.Assert;
import org.zalava.assistant.conversation.application.port.in.ActorConversations;
import org.zalava.assistant.conversation.application.port.in.ConversationRepository;
import org.zalava.assistant.conversation.domain.ActorConversationId;
import org.zalava.assistant.conversation.domain.ConversationMessage;

/**
 * Spring AI {@link SessionRepository} adapter backed by Zalava's append-only {@link
 * ConversationRepository} and actor-scoped {@link ActorConversations} ports.
 */
public final class ZalavaSessionRepository implements SessionRepository {

  private final ConversationRepository conversations;
  private final ActorConversations actorConversations;
  private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

  public ZalavaSessionRepository(ConversationRepository conversations) {
    this(conversations, null);
  }

  public ZalavaSessionRepository(
      ConversationRepository conversations, ActorConversations actorConversations) {
    Assert.notNull(conversations, "conversations cannot be null");
    this.conversations = conversations;
    this.actorConversations = actorConversations;
  }

  @Override
  public Session save(Session session) {
    Assert.notNull(session, "session cannot be null");
    sessions.put(session.id(), session);
    return session;
  }

  @Override
  public boolean saveIfAbsent(Session session) {
    Assert.notNull(session, "session cannot be null");
    synchronized (lockFor(session.id())) {
      if (sessions.containsKey(session.id()) || !conversationMessages(session.id()).isEmpty()) {
        return false;
      }
      sessions.put(session.id(), session);
      return true;
    }
  }

  @Override
  public Session findById(String sessionId) {
    Assert.hasText(sessionId, "sessionId cannot be null or empty");
    Session existing = sessions.get(sessionId);
    if (existing != null) {
      return existing;
    }
    if (!conversationMessages(sessionId).isEmpty()) {
      Session reconstructed = Session.builder().id(sessionId).createdAt(Instant.EPOCH).build();
      Session raced = sessions.putIfAbsent(sessionId, reconstructed);
      return raced != null ? raced : reconstructed;
    }
    return null;
  }

  @Override
  public List<Session> findByMetadata(String name, String value) {
    Assert.hasText(name, "name cannot be null or empty");
    Assert.notNull(value, "value cannot be null");
    return sessions.values().stream()
        .filter(
            session -> {
              Object candidate = session.metadata().get(name);
              return candidate != null && value.equals(candidate.toString());
            })
        .toList();
  }

  @Override
  public void delete(String sessionId) {
    Assert.hasText(sessionId, "sessionId cannot be null or empty");
    synchronized (lockFor(sessionId)) {
      sessions.remove(sessionId);
      actorConversation(sessionId)
          .ifPresentOrElse(
              actor -> actorConversations.delete(actor.actor(), actor.reference()),
              () -> conversations.deleteByConversationId(sessionId));
    }
  }

  @Override
  public int deleteExpiredSessions(Instant now) {
    Assert.notNull(now, "now cannot be null");
    int removed = 0;
    for (Session session : List.copyOf(sessions.values())) {
      if (session.expiresAt() != null && !session.expiresAt().isAfter(now)) {
        delete(session.id());
        removed++;
      }
    }
    return removed;
  }

  @Override
  public void appendEvent(SessionEvent event) {
    Assert.notNull(event, "event cannot be null");
    if (!event.hasMessage()) {
      return;
    }
    List<ConversationMessage> converted = persistableMessages(List.of(event.getMessage()));
    if (converted.isEmpty()) {
      return;
    }
    appendConversationMessages(event.getSessionId(), converted);
  }

  @Override
  public boolean appendEvents(String sessionId, List<SessionEvent> events, long expectedVersion) {
    Assert.hasText(sessionId, "sessionId cannot be null or empty");
    Assert.notNull(events, "events cannot be null");
    synchronized (lockFor(sessionId)) {
      if (getEventVersion(sessionId) != expectedVersion) {
        return false;
      }
      List<Message> rawMessages =
          events.stream().filter(SessionEvent::hasMessage).map(SessionEvent::getMessage).toList();
      List<ConversationMessage> converted = persistableMessages(rawMessages);
      if (!converted.isEmpty()) {
        appendConversationMessages(sessionId, converted);
      }
      return true;
    }
  }

  @Override
  public long getEventVersion(String sessionId) {
    Assert.hasText(sessionId, "sessionId cannot be null or empty");
    return conversationMessages(sessionId).size();
  }

  @Override
  public List<SessionEvent> findEvents(String sessionId, EventFilter filter) {
    Assert.hasText(sessionId, "sessionId cannot be null or empty");
    List<ConversationMessage> stored = conversationMessages(sessionId);
    List<SessionEvent> events = new ArrayList<>(stored.size());
    for (int i = 0; i < stored.size(); i++) {
      events.add(
          SessionEvent.builder()
              .id(sessionId + ":" + i)
              .sessionId(sessionId)
              .timestamp(Instant.EPOCH)
              .type(EventType.MESSAGE)
              .message(toSpringAiMessage(stored.get(i)))
              .build());
    }
    return filter == null ? List.copyOf(events) : filter.apply(events);
  }

  private Object lockFor(String sessionId) {
    return locks.computeIfAbsent(sessionId, ignored -> new Object());
  }

  private void appendConversationMessages(String sessionId, List<ConversationMessage> converted) {
    actorConversation(sessionId)
        .ifPresentOrElse(
            actor -> actorConversations.appendAll(actor.actor(), actor.reference(), converted),
            () -> conversations.appendAll(sessionId, converted));
  }

  private List<ConversationMessage> conversationMessages(String sessionId) {
    return actorConversation(sessionId)
        .map(actor -> actorConversations.findByReference(actor.actor(), actor.reference()))
        .orElseGet(() -> conversations.findByConversationId(sessionId));
  }

  private Optional<ActorConversationId> actorConversation(String sessionId) {
    if (actorConversations == null) {
      return Optional.empty();
    }
    try {
      return Optional.of(ActorConversationId.parse(sessionId));
    } catch (IllegalArgumentException ignored) {
      return Optional.empty();
    }
  }

  private static List<ConversationMessage> persistableMessages(List<Message> messages) {
    return messages.stream()
        .filter(message -> message.getText() != null && !message.getText().isBlank())
        .map(ZalavaSessionRepository::toConversationMessage)
        .toList();
  }

  private static ConversationMessage toConversationMessage(Message message) {
    return new ConversationMessage(
        switch (message.getMessageType()) {
          case USER -> ConversationMessage.Role.USER;
          case ASSISTANT -> ConversationMessage.Role.ASSISTANT;
          case SYSTEM -> ConversationMessage.Role.SYSTEM;
          default ->
              throw new IllegalArgumentException(
                  "Unsupported persisted chat message: " + message.getMessageType());
        },
        message.getText(),
        attachmentNames(message),
        (String) message.getMetadata().get("zalava.runId"));
  }

  private static List<String> attachmentNames(Message message) {
    Object value = message.getMetadata().get("zalava.attachmentNames");
    if (!(value instanceof List<?> names)) {
      return List.of();
    }
    return names.stream().map(String.class::cast).toList();
  }

  private static Message toSpringAiMessage(ConversationMessage message) {
    return switch (message.role()) {
      case USER ->
          message.attachmentNames().isEmpty()
              ? new UserMessage(message.text())
              : UserMessage.builder()
                  .text(message.text())
                  .metadata(Map.of("zalava.attachmentNames", message.attachmentNames()))
                  .build();
      case ASSISTANT ->
          message.runId() == null
              ? new AssistantMessage(message.text())
              : AssistantMessage.builder()
                  .content(message.text())
                  .properties(Map.of("zalava.runId", message.runId()))
                  .build();
      case SYSTEM -> new SystemMessage(message.text());
    };
  }
}
