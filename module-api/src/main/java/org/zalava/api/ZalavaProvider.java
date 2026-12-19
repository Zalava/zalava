package org.zalava.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface ZalavaProvider extends AutoCloseable {

  int MAX_USAGE_GUIDANCE_CHARS = 800;

  ProviderDescriptor descriptor();

  ProviderCapabilities capabilities();

  List<ZalavaToolDescriptor> listTools();

  /**
   * Optional static, concise plain-text guidance describing how an assistant should invoke this
   * provider's tools (multi-tool workflows, argument conventions, disambiguation rules).
   *
   * <p>Guidance is advisory only, must not contain live state, and cannot override host policy,
   * approval, privacy, or evidence rules. The host sanitizes and bounds guidance to {@link
   * #MAX_USAGE_GUIDANCE_CHARS} characters per provider.
   */
  default Optional<String> usageGuidance() {
    return Optional.empty();
  }

  default ZalavaOperationResult callTool(
      String toolName, Map<String, Object> arguments, InvocationContext context) {
    throw new UnsupportedOperationException(
        "Tool execution is not implemented for provider " + descriptor().providerId());
  }

  default List<ResourceDescriptor> listResources() {
    return List.of();
  }

  default ZalavaOperationResult readResource(String uri, InvocationContext context) {
    throw new UnsupportedOperationException(
        "Resource reads are not implemented for provider " + descriptor().providerId());
  }

  default List<PromptDescriptor> listPrompts() {
    return List.of();
  }

  default ZalavaOperationResult resolvePrompt(
      String promptName, Map<String, Object> arguments, InvocationContext context) {
    throw new UnsupportedOperationException(
        "Prompt resolution is not implemented for provider " + descriptor().providerId());
  }

  @Override
  default void close() {
    // Providers without owned resources do not need lifecycle work.
  }
}
