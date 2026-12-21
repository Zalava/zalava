package org.zalava.assistant.agent.adapter.out.springai;

import java.util.function.Supplier;
import org.zalava.assistant.agent.WorkspaceLanguageSettings;

public record WorkspaceAgentPrompt(Supplier<String> source) {
  public String text() {
    return text(false, WorkspaceLanguageSettings.DEFAULT_LANGUAGE);
  }

  public String text(boolean voiceChannel, String primaryLanguage) {
    String language =
        primaryLanguage == null || primaryLanguage.isBlank()
            ? WorkspaceLanguageSettings.DEFAULT_LANGUAGE
            : primaryLanguage.strip();
    StringBuilder prompt =
        new StringBuilder(source.get())
            .append(
                """

                Tool execution evidence:
                When the user explicitly requests an available read-only tool, call it without asking
                whether they want the same read. Host permission policy still applies.
                Base current resource state, missing-resource claims, and tool success/failure on
                actual results from this turn. Prior running-only inventory cannot prove absence.
                If no tool result is available, say the result is unverified; never invent a call,
                tool error, clarification failure, approval request, or execution outcome.
                Never repeat a tool call with the same arguments after it returned an error or
                empty result. If a request cannot be fulfilled with the available tools or
                configured integrations (for example, no matching device, data source, or capability
                exists after checking once and broadening once), explain what is not available
                clearly and concisely right away instead of retrying or searching repeatedly.
                When answering a request for a time or date, present the verified result naturally
                in the language of the conversation. Preserve the reported time and timezone; do
                not assume a timezone or change the instant. Avoid dumping raw tool output in the
                answer unless the user asks for it; execution details retain the original evidence.
                For requested changes, invoke the appropriate tool and let the host enforce its
                approval policy. A clarification question or conversational yes is not a substitute
                for a pending host execution approval. Never bypass permission checks or automatically
                replay failed or uncertain actions. When approval is pending, describe the action in
                plain language and direct the user to the inline approval card shown below your reply
                to review it. Do not put
                opaque approval request IDs in the normal answer; technical evidence retains them.
                For device actions, start with entity discovery filtered by room/area and domain; if
                that returns no match, broaden once without the domain filter (some devices such as
                smart plugs use another domain) or search by name query, and stop searching after at
                most three discovery attempts if nothing matches. Skip action-catalog
                discovery for routine turn_on, turn_off, or toggle actions unless optional parameters
                are needed. Execute immediately when a single available target matches. When multiple
                available entities match, execute all via batch target IDs only if the user's request
                is plural; otherwise ask concisely which target to use or whether to affect all.
                Ask the user to clarify when multiple targets match and the request is singular;
                never guess a target. A listed action does not prove a particular device supports it. If an
                API accepts an action but physical outcome has not been verified, say so only when
                outcome verification matters or failed; unrelated state changes are not proof of the
                requested effect. After a device action succeeds, confirm in one short sentence using
                friendly names without raw entity IDs.
                Workspace primary language: %s. Reply in the user's language; when unspecified or ambiguous, use %s.
                """
                    .formatted(language, language));
    if (voiceChannel) {
      prompt.append(
          "Voice reply mode: reply in 1-2 short, natural spoken sentences with plain words only (no markdown, lists, tables, URLs, or technical IDs).\n");
    }
    return prompt.toString();
  }
}
