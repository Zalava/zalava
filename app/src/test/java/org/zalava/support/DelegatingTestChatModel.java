package org.zalava.support;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import reactor.core.publisher.Flux;

/**
 * Shared primary {@link ChatModel} for component and acceptance tests that delegates to a per-test
 * model and resets after each test so contexts can be reused without {@code @TestBean} or custom
 * {@code @TestConfiguration} classes.
 */
public final class DelegatingTestChatModel implements ChatModel {

  private static final ChatModel DEFAULT_MODEL = new DeterministicChatModel();

  private final AtomicReference<ChatModel> delegate = new AtomicReference<>(DEFAULT_MODEL);

  public <T extends ChatModel> T use(T customDelegate) {
    delegate.set(Objects.requireNonNull(customDelegate, "customDelegate must not be null"));
    return customDelegate;
  }

  public void reset() {
    delegate.set(DEFAULT_MODEL);
  }

  @Override
  public ChatResponse call(Prompt prompt) {
    return delegate.get().call(prompt);
  }

  @Override
  public Flux<ChatResponse> stream(Prompt prompt) {
    return delegate.get().stream(prompt);
  }

  @Override
  public ChatOptions getOptions() {
    return delegate.get().getOptions();
  }

  private static final class DeterministicChatModel implements ChatModel {

    private final ChatOptions options = ToolCallingChatOptions.builder().build();

    @Override
    public ChatResponse call(Prompt prompt) {
      return new ChatResponse(
          List.of(
              new Generation(new AssistantMessage("Hello from the shared component test model."))));
    }

    @Override
    public ChatOptions getOptions() {
      return options;
    }
  }
}
