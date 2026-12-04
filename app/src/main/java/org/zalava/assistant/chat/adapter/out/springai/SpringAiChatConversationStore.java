package org.zalava.assistant.chat.adapter.out.springai;

import java.util.List;
import org.springframework.ai.chat.messages.Message;
import org.zalava.assistant.chat.application.port.out.ChatConversationStore;
import org.zalava.assistant.chat.domain.ChatMessage;
import org.zalava.assistant.conversation.adapter.out.springai.AppendableChatMemoryRepository;

/** Compatibility adapter for callers still supplying the Spring AI conversation repository. */
public final class SpringAiChatConversationStore implements ChatConversationStore {
  private final AppendableChatMemoryRepository repository;

  public SpringAiChatConversationStore(AppendableChatMemoryRepository repository) {
    this.repository = repository;
  }

  @Override
  public List<String> findConversationIds() {
    return repository.findConversationIds();
  }

  @Override
  public List<ChatMessage> findByConversationId(String id) {
    return repository.findByConversationId(id).stream()
        .map(message -> new ChatMessage(role(message), message.getText()))
        .toList();
  }

  @Override
  public void saveEmptyConversation(String id) {
    repository.saveAll(id, List.of());
  }

  private static ChatMessage.Role role(Message message) {
    return switch (message.getMessageType()) {
      case USER -> ChatMessage.Role.USER;
      case ASSISTANT -> ChatMessage.Role.ASSISTANT;
      case SYSTEM -> ChatMessage.Role.SYSTEM;
      default ->
          throw new IllegalArgumentException(
              "Unsupported persisted chat message: " + message.getMessageType());
    };
  }
}
