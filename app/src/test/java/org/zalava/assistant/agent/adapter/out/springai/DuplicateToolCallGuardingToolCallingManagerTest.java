package org.zalava.assistant.agent.adapter.out.springai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallDecisions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;

class DuplicateToolCallGuardingToolCallingManagerTest {

  @Test
  void blocksBackToBackDuplicateCallWithReorderedJsonKeys() {
    ToolCallingManager delegate = mock(ToolCallingManager.class);
    DuplicateToolCallGuardingToolCallingManager guard =
        new DuplicateToolCallGuardingToolCallingManager(delegate, 6);

    AssistantMessage firstCall =
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(
                    new AssistantMessage.ToolCall(
                        "call-1",
                        "function",
                        "home_assistant_entities",
                        "{\"area\":\"salón\",\"domain\":\"light\"}")))
            .build();
    ToolResponseMessage firstResponse =
        ToolResponseMessage.builder()
            .responses(
                List.of(
                    new ToolResponseMessage.ToolResponse(
                        "call-1",
                        "home_assistant_entities",
                        "{\"error\":\"No Home Assistant area matched.\"}")))
            .build();
    Prompt prompt =
        new Prompt(List.of(new UserMessage("Enciende la luz"), firstCall, firstResponse));

    AssistantMessage repeatedCall =
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(
                    new AssistantMessage.ToolCall(
                        "call-2",
                        "function",
                        "home_assistant_entities",
                        "{\"domain\":\"light\",\"area\":\"salón\"}")))
            .build();
    ChatResponse response = new ChatResponse(List.of(new Generation(repeatedCall)));

    ToolExecutionResult result = guard.executeToolCalls(prompt, response);

    verifyNoInteractions(delegate);
    List<Message> history = result.conversationHistory();
    assertThat(history).hasSize(5);
    assertThat(history.get(3)).isSameAs(repeatedCall);
    ToolResponseMessage blocked = (ToolResponseMessage) history.get(4);
    assertThat(blocked.getResponses()).hasSize(1);
    assertThat(blocked.getResponses().getFirst().id()).isEqualTo("call-2");
    assertThat(blocked.getResponses().getFirst().responseData())
        .contains("Duplicate tool call blocked");
  }

  @Test
  void allowsSameToolWithDifferentArguments() {
    ToolCallingManager delegate = mock(ToolCallingManager.class);
    ToolExecutionResult delegatedResult =
        ToolExecutionResult.builder().conversationHistory(List.of()).build();
    when(delegate.executeToolCalls(any(Prompt.class), any(ChatResponse.class)))
        .thenReturn(delegatedResult);
    DuplicateToolCallGuardingToolCallingManager guard =
        new DuplicateToolCallGuardingToolCallingManager(delegate, 6);

    AssistantMessage firstCall =
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(
                    new AssistantMessage.ToolCall(
                        "call-1",
                        "function",
                        "home_assistant_entities",
                        "{\"area\":\"salón\",\"domain\":\"light\"}")))
            .build();
    ToolResponseMessage firstResponse =
        ToolResponseMessage.builder()
            .responses(
                List.of(
                    new ToolResponseMessage.ToolResponse(
                        "call-1", "home_assistant_entities", "{\"entities\":[]}")))
            .build();
    Prompt prompt =
        new Prompt(List.of(new UserMessage("Enciende la luz"), firstCall, firstResponse));

    AssistantMessage broadenedCall =
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(
                    new AssistantMessage.ToolCall(
                        "call-2",
                        "function",
                        "home_assistant_entities",
                        "{\"area\":\"Living Room\",\"domain\":\"light\"}")))
            .build();
    ChatResponse response = new ChatResponse(List.of(new Generation(broadenedCall)));

    ToolExecutionResult result = guard.executeToolCalls(prompt, response);

    assertThat(result).isSameAs(delegatedResult);
    verify(delegate).executeToolCalls(prompt, response);
  }

  @Test
  void allowsSameCallWhenAnotherToolRanInBetween() {
    ToolCallingManager delegate = mock(ToolCallingManager.class);
    ToolExecutionResult delegatedResult =
        ToolExecutionResult.builder().conversationHistory(List.of()).build();
    when(delegate.executeToolCalls(any(Prompt.class), any(ChatResponse.class)))
        .thenReturn(delegatedResult);
    DuplicateToolCallGuardingToolCallingManager guard =
        new DuplicateToolCallGuardingToolCallingManager(delegate, 6);

    AssistantMessage read1 =
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(
                    new AssistantMessage.ToolCall(
                        "call-1", "function", "read_state", "{\"id\":\"lamp\"}")))
            .build();
    ToolResponseMessage resp1 =
        ToolResponseMessage.builder()
            .responses(List.of(new ToolResponseMessage.ToolResponse("call-1", "read_state", "off")))
            .build();
    AssistantMessage toggle =
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(
                    new AssistantMessage.ToolCall(
                        "call-2", "function", "turn_on", "{\"id\":\"lamp\"}")))
            .build();
    ToolResponseMessage resp2 =
        ToolResponseMessage.builder()
            .responses(List.of(new ToolResponseMessage.ToolResponse("call-2", "turn_on", "ok")))
            .build();
    Prompt prompt =
        new Prompt(List.of(new UserMessage("Turn on lamp"), read1, resp1, toggle, resp2));

    AssistantMessage read2 =
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(
                    new AssistantMessage.ToolCall(
                        "call-3", "function", "read_state", "{\"id\":\"lamp\"}")))
            .build();
    ChatResponse response = new ChatResponse(List.of(new Generation(read2)));

    ToolExecutionResult result = guard.executeToolCalls(prompt, response);

    assertThat(result).isSameAs(delegatedResult);
    verify(delegate).executeToolCalls(prompt, response);
  }

  @Test
  void delegatesOnceMaxCallsPerToolIsReached() {
    ToolCallingManager delegate = mock(ToolCallingManager.class);
    ToolExecutionResult delegatedResult =
        ToolExecutionResult.builder().conversationHistory(List.of()).build();
    when(delegate.executeToolCalls(any(Prompt.class), any(ChatResponse.class)))
        .thenReturn(delegatedResult);
    DuplicateToolCallGuardingToolCallingManager guard =
        new DuplicateToolCallGuardingToolCallingManager(delegate, 1);

    AssistantMessage call1 =
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(new AssistantMessage.ToolCall("call-1", "function", "ping_tool", "{}")))
            .build();
    ToolResponseMessage resp1 =
        ToolResponseMessage.builder()
            .responses(List.of(new ToolResponseMessage.ToolResponse("call-1", "ping_tool", "ok")))
            .build();
    Prompt prompt = new Prompt(List.of(new UserMessage("Ping"), call1, resp1));

    AssistantMessage call2 =
        AssistantMessage.builder()
            .content("")
            .toolCalls(
                List.of(new AssistantMessage.ToolCall("call-2", "function", "ping_tool", "{}")))
            .build();
    ChatResponse response = new ChatResponse(List.of(new Generation(call2)));

    ToolExecutionResult result = guard.executeToolCalls(prompt, response);

    assertThat(result).isSameAs(delegatedResult);
    verify(delegate).executeToolCalls(prompt, response);
  }

  @Test
  void delegatesExplicitToolCallDecisionsWithoutBlocking() {
    ToolCallingManager delegate = mock(ToolCallingManager.class);
    ToolExecutionResult delegatedResult =
        ToolExecutionResult.builder().conversationHistory(List.of()).build();
    ToolCallDecisions decisions = mock(ToolCallDecisions.class);
    when(delegate.executeToolCalls(
            any(Prompt.class), any(ChatResponse.class), any(ToolCallDecisions.class)))
        .thenReturn(delegatedResult);
    DuplicateToolCallGuardingToolCallingManager guard =
        new DuplicateToolCallGuardingToolCallingManager(delegate, 6);

    Prompt prompt = new Prompt(List.of(new UserMessage("Approve")));
    ChatResponse response = new ChatResponse(List.of(new Generation(new AssistantMessage("ok"))));

    ToolExecutionResult result = guard.executeToolCalls(prompt, response, decisions);

    assertThat(result).isSameAs(delegatedResult);
    verify(delegate).executeToolCalls(prompt, response, decisions);
  }
}
