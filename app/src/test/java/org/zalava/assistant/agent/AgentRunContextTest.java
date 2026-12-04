package org.zalava.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AgentRunContextTest {

  @Test
  void bindsNestsClearsAndRestoresRunIdWithScopedValue() {
    assertThat(AgentRunContext.current()).isEmpty();

    String result =
        AgentRunContext.call(
            "run-outer",
            () -> {
              assertThat(AgentRunContext.current()).contains("run-outer");
              AgentRunContext.call(
                  "run-inner",
                  () -> {
                    assertThat(AgentRunContext.current()).contains("run-inner");
                    return null;
                  });
              assertThat(AgentRunContext.current()).contains("run-outer");
              AgentRunContext.call(
                  null,
                  () -> {
                    assertThat(AgentRunContext.current()).isEmpty();
                    return null;
                  });
              assertThat(AgentRunContext.current()).contains("run-outer");
              return "done";
            });

    assertThat(result).isEqualTo("done");
    assertThat(AgentRunContext.current()).isEmpty();
  }

  @Test
  void restoresPreviousBindingWhenOperationThrows() {
    AgentRunContext.call(
        "run-outer",
        () -> {
          assertThatThrownBy(
                  () ->
                      AgentRunContext.call(
                          "run-failing",
                          () -> {
                            assertThat(AgentRunContext.current()).contains("run-failing");
                            throw new IllegalStateException("boom");
                          }))
              .isInstanceOf(IllegalStateException.class)
              .hasMessage("boom");
          assertThat(AgentRunContext.current()).contains("run-outer");
          return null;
        });

    assertThat(AgentRunContext.current()).isEmpty();
  }
}
