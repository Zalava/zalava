package org.zalava.assistant.chat.application;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import org.zalava.assistant.agent.AgentRunContext;
import org.zalava.assistant.agent.application.port.in.AgentExecution;
import org.zalava.assistant.agent.application.port.in.AgentStreamListener;
import org.zalava.assistant.agent.domain.AgentRequest;
import org.zalava.assistant.chat.application.port.in.ActorChatCommands;
import org.zalava.assistant.chat.application.port.in.ActorChatQueries;
import org.zalava.assistant.chat.application.port.in.ActorChatStreamListener;
import org.zalava.assistant.chat.domain.ActorChatTurn;
import org.zalava.assistant.chat.domain.ChatMessage;
import org.zalava.assistant.conversation.application.port.in.ActorConversations;
import org.zalava.assistant.conversation.domain.ActorConversationId;
import org.zalava.assistant.conversation.domain.ConversationMessage;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.assistant.conversation.domain.ConversationSummary;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.identity.accounts.application.port.out.AccountStore;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.tasks.capture.ActorTaskCreationContext;

/** Actor-bound product chat orchestration over the owner-scoped conversation port. */
public final class ActorChatUseCases implements ActorChatCommands, ActorChatQueries {
  private final AgentExecution agent;
  private final ActorConversations conversations;
  private final ActorTaskCreationContext taskCreation;
  private final ActorExecutionContext actorExecution;
  private final AccountStore accounts;
  private final Predicate<String> approvalRunLookup;

  public ActorChatUseCases(
      AgentExecution agent,
      ActorConversations conversations,
      ActorTaskCreationContext taskCreation,
      ActorExecutionContext actorExecution,
      AccountStore accounts) {
    this(agent, conversations, taskCreation, actorExecution, accounts, runId -> false);
  }

  public ActorChatUseCases(
      AgentExecution agent,
      ActorConversations conversations,
      ActorTaskCreationContext taskCreation,
      ActorExecutionContext actorExecution,
      AccountStore accounts,
      Predicate<String> approvalRunLookup) {
    this.agent = agent;
    this.conversations = conversations;
    this.taskCreation = taskCreation;
    this.actorExecution = actorExecution;
    this.accounts = accounts;
    this.approvalRunLookup = Objects.requireNonNull(approvalRunLookup);
  }

  @Override
  public ActorChatTurn chat(Actor actor, ConversationReference conversation, String message) {
    requireOwned(actor, conversation);
    var account =
        accounts
            .findById(actor.accountId())
            .filter(value -> value.enabled())
            .orElseThrow(() -> new IllegalStateException("Actor account is unavailable"));
    var capture =
        taskCreation.capture(
            () ->
                actorExecution.call(
                    actor,
                    account.role(),
                    () ->
                        agent.respondTo(
                            new ActorConversationId(actor, conversation).value(), message)));
    return new ActorChatTurn(capture.value(), capture.taskReferences());
  }

  @Override
  public ActorChatTurn streamChat(
      Actor actor,
      ConversationReference conversation,
      String message,
      ActorChatStreamListener listener) {
    return streamChatInput(actor, conversation, AgentRequest.question(message), listener);
  }

  @Override
  public ActorChatTurn streamChatInput(
      Actor actor,
      ConversationReference conversation,
      AgentRequest request,
      ActorChatStreamListener listener) {
    requireOwned(actor, conversation);
    var account =
        accounts
            .findById(actor.accountId())
            .filter(value -> value.enabled())
            .orElseThrow(() -> new IllegalStateException("Actor account is unavailable"));
    String[] executionId = new String[1];
    var capture =
        taskCreation.capture(
            () -> {
              try {
                return actorExecution.call(
                    actor,
                    account.role(),
                    () ->
                        respondTo(
                            new ActorConversationId(actor, conversation).value(),
                            request,
                            new AgentStreamListener() {
                              @Override
                              public void onDelta(String text) {
                                listener.onDelta(text);
                              }

                              @Override
                              public void onComplete(String fullText) {
                                executionId[0] = AgentRunContext.current().orElse(null);
                              }

                              @Override
                              public void onError(RuntimeException failure) {
                                executionId[0] = AgentRunContext.current().orElse(null);
                              }
                            }));
              } catch (RuntimeException failure) {
                if (executionId[0] != null && approvalRunLookup.test(executionId[0])) {
                  conversations.appendAll(
                      actor,
                      conversation,
                      List.of(
                          new ConversationMessage(
                              ConversationMessage.Role.ASSISTANT,
                              "Zalava could not complete that request.",
                              List.of(),
                              executionId[0])));
                }
                listener.onError(failure, executionId[0]);
                throw failure;
              }
            });
    String replyText = capture.value();
    if ((replyText == null || replyText.isBlank())
        && executionId[0] != null
        && approvalRunLookup.test(executionId[0])) {
      replyText = "Permission requested.";
      conversations.appendAll(
          actor,
          conversation,
          List.of(
              new ConversationMessage(
                  ConversationMessage.Role.ASSISTANT, replyText, List.of(), executionId[0])));
    }
    listener.onComplete(replyText, capture.taskReferences(), executionId[0]);
    return new ActorChatTurn(replyText, capture.taskReferences());
  }

  @Override
  public ConversationReference createWebConversation(Actor actor) {
    ConversationReference reference = ConversationReference.newReference();
    conversations.saveAll(actor, reference, List.of());
    return reference;
  }

  @Override
  public List<ConversationReference> conversations(Actor actor) {
    return conversations.findReferences(actor);
  }

  @Override
  public List<ConversationSummary> summaries(Actor actor) {
    return conversations.summaries(actor);
  }

  @Override
  public void rename(Actor actor, ConversationReference conversation, String title) {
    requireOwned(actor, conversation);
    conversations.rename(actor, conversation, ConversationSummary.requireTitle(title));
  }

  @Override
  public List<ChatMessage> history(Actor actor, ConversationReference conversation) {
    requireOwned(actor, conversation);
    return conversations.findByReference(actor, conversation).stream()
        .map(
            message ->
                new ChatMessage(
                    ChatMessage.Role.valueOf(message.role().name()),
                    message.text(),
                    message.attachmentNames(),
                    message.runId()))
        .toList();
  }

  private String respondTo(
      String conversationId, AgentRequest request, AgentStreamListener listener) {
    return request.attachmentContext().isEmpty()
        ? agent.respondTo(conversationId, request.question(), listener)
        : agent.respondToInput(conversationId, request, listener);
  }

  private void requireOwned(Actor actor, ConversationReference conversation) {
    if (!conversations.findReferences(actor).contains(conversation)) {
      throw new IllegalArgumentException("Conversation not found");
    }
  }
}
