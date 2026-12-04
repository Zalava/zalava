package org.zalava.assistant.conversation.adapter.out.springai;

import java.util.List;
import org.springframework.ai.chat.messages.Message;

/**
 * Append-only Spring AI message repository contract used by Zalava's conversation memory adapter.
 *
 * <p>Zalava retains complete history for audit and rollback and applies any prompt window only when
 * reading, so writes must support explicit appends rather than overwriting with trimmed windows.
 */
public interface AppendableChatMemoryRepository {

  List<String> findConversationIds();

  List<Message> findByConversationId(String conversationId);

  void saveAll(String conversationId, List<Message> messages);

  void appendAll(String conversationId, List<Message> messages);

  void deleteByConversationId(String conversationId);
}
