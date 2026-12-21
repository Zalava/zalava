package org.zalava.assistant.agent.adapter.out.springai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallDecisions;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.util.Assert;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Stateless {@link ToolCallingManager} decorator that blocks back-to-back duplicate tool calls with
 * identical canonical arguments within the same user turn while preserving limit handling and
 * explicit approval/decision continuations.
 */
public final class DuplicateToolCallGuardingToolCallingManager implements ToolCallingManager {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private final ToolCallingManager delegate;
  private final int maxCallsPerTool;

  public DuplicateToolCallGuardingToolCallingManager(
      ToolCallingManager delegate, int maxCallsPerTool) {
    Assert.notNull(delegate, "delegate cannot be null");
    Assert.isTrue(maxCallsPerTool > 0, "maxCallsPerTool must be greater than 0");
    this.delegate = delegate;
    this.maxCallsPerTool = maxCallsPerTool;
  }

  @Override
  public List<ToolDefinition> resolveToolDefinitions(ToolCallingChatOptions chatOptions) {
    return delegate.resolveToolDefinitions(chatOptions);
  }

  @Override
  public ToolExecutionResult executeToolCalls(
      Prompt prompt, ChatResponse chatResponse, ToolCallDecisions decisions) {
    return delegate.executeToolCalls(prompt, chatResponse, decisions);
  }

  @Override
  public ToolExecutionResult executeToolCalls(Prompt prompt, ChatResponse chatResponse) {
    Assert.notNull(prompt, "prompt cannot be null");
    Assert.notNull(chatResponse, "chatResponse cannot be null");
    Optional<Generation> generation =
        chatResponse.getResults().stream()
            .filter(candidate -> candidate.getOutput().hasToolCalls())
            .findFirst();
    if (generation.isEmpty()) {
      return delegate.executeToolCalls(prompt, chatResponse);
    }

    AssistantMessage assistantMessage = generation.get().getOutput();
    List<AssistantMessage.ToolCall> requestedCalls = assistantMessage.getToolCalls();
    if (requestedCalls.isEmpty()) {
      return delegate.executeToolCalls(prompt, chatResponse);
    }

    List<Message> instructions = prompt.getInstructions();
    int turnStart = findTurnStart(instructions);
    Map<String, Integer> priorCounts = countPriorCalls(instructions, turnStart);
    for (AssistantMessage.ToolCall call : requestedCalls) {
      if (priorCounts.getOrDefault(call.name(), 0) >= maxCallsPerTool) {
        return delegate.executeToolCalls(prompt, chatResponse);
      }
    }

    Set<ToolCallSignature> previousRound = findPreviousRoundSignatures(instructions, turnStart);
    if (!previousRound.isEmpty() && allRepeated(requestedCalls, previousRound)) {
      List<ToolResponseMessage.ToolResponse> responses = new ArrayList<>(requestedCalls.size());
      for (AssistantMessage.ToolCall call : requestedCalls) {
        responses.add(
            new ToolResponseMessage.ToolResponse(
                call.id(), call.name(), blockedPayload(call.name())));
      }
      List<Message> conversationHistory = new ArrayList<>(instructions.size() + 2);
      conversationHistory.addAll(instructions);
      conversationHistory.add(assistantMessage);
      conversationHistory.add(ToolResponseMessage.builder().responses(responses).build());
      return ToolExecutionResult.builder().conversationHistory(conversationHistory).build();
    }

    return delegate.executeToolCalls(prompt, chatResponse);
  }

  private static int findTurnStart(List<Message> instructions) {
    for (int i = instructions.size() - 1; i >= 0; i--) {
      if (instructions.get(i) instanceof UserMessage) {
        return i + 1;
      }
    }
    return 0;
  }

  private static Map<String, Integer> countPriorCalls(List<Message> instructions, int turnStart) {
    Map<String, Integer> counts = new HashMap<>();
    for (int i = turnStart; i < instructions.size(); i++) {
      if (instructions.get(i) instanceof AssistantMessage prior && prior.hasToolCalls()) {
        for (AssistantMessage.ToolCall call : prior.getToolCalls()) {
          counts.merge(call.name(), 1, Integer::sum);
        }
      }
    }
    return counts;
  }

  private static Set<ToolCallSignature> findPreviousRoundSignatures(
      List<Message> instructions, int turnStart) {
    int index = instructions.size() - 1;
    while (index >= turnStart && instructions.get(index) instanceof ToolResponseMessage) {
      index--;
    }
    if (index < turnStart) {
      return Set.of();
    }
    Message candidate = instructions.get(index);
    if (!(candidate instanceof AssistantMessage prior) || !prior.hasToolCalls()) {
      return Set.of();
    }
    Set<ToolCallSignature> signatures = new HashSet<>();
    for (AssistantMessage.ToolCall call : prior.getToolCalls()) {
      signatures.add(signature(call));
    }
    return signatures;
  }

  private static boolean allRepeated(
      List<AssistantMessage.ToolCall> requestedCalls, Set<ToolCallSignature> previousRound) {
    for (AssistantMessage.ToolCall call : requestedCalls) {
      if (!previousRound.contains(signature(call))) {
        return false;
      }
    }
    return true;
  }

  private static ToolCallSignature signature(AssistantMessage.ToolCall call) {
    return new ToolCallSignature(call.name(), canonicalArguments(call.arguments()));
  }

  private static Object canonicalArguments(String rawArguments) {
    if (rawArguments == null) {
      return "";
    }
    String trimmed = rawArguments.trim();
    if (trimmed.isEmpty()) {
      return "";
    }
    try {
      JsonNode node = OBJECT_MAPPER.readTree(trimmed);
      return node == null ? trimmed : node;
    } catch (JacksonException ignored) {
      return trimmed;
    }
  }

  private static String blockedPayload(String toolName) {
    return OBJECT_MAPPER.writeValueAsString(
        Map.of(
            "error",
            "Duplicate tool call blocked: '"
                + toolName
                + "' was already called with identical arguments in the previous step. "
                + "Do not repeat the same call; change the arguments, try a different tool, "
                + "or answer or explain the limitation directly to the user."));
  }

  private record ToolCallSignature(String name, Object canonicalArguments) {}
}
