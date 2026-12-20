package org.zalava.assistant.agent.adapter.out.springai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WorkspaceAgentPromptTest {
  @Test
  void customizedInstructionsRetainToolEvidenceAndApprovalBoundaries() {
    String prompt = new WorkspaceAgentPrompt(() -> "Custom household instructions.").text();
    assertThat(prompt)
        .startsWith("Custom household instructions.")
        .contains(
            "actual results from this turn",
            "say the result is unverified",
            "without asking",
            "Host permission policy still applies",
            "never invent a call",
            "present the verified result naturally",
            "in the language of the conversation",
            "Preserve the reported time and timezone",
            "not assume a timezone or change the instant",
            "execution details retain the original evidence",
            "Do not put",
            "inline approval card shown below your reply",
            "Never bypass",
            "Ask the user to clarify when multiple targets match",
            "never guess a target",
            "physical outcome has not been",
            "unrelated state changes are not proof",
            "plural",
            "friendly names without raw entity IDs",
            "broaden once without the domain filter",
            "three discovery attempts",
            "Workspace primary language: en.")
        .doesNotContain("Voice reply mode:");

    String voiceSpanish =
        new WorkspaceAgentPrompt(() -> "Custom household instructions.").text(true, "es");
    assertThat(voiceSpanish)
        .contains("Workspace primary language: es.")
        .contains("Voice reply mode:")
        .contains("1-2 short, natural spoken sentences");
  }
}
