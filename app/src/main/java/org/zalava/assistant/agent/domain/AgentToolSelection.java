package org.zalava.assistant.agent.domain;

import java.util.List;
import java.util.Map;

public record AgentToolSelection(
    List<Object> tools,
    List<ToolSummary> toolSummaries,
    List<ToolDefinitionSummary> toolDefinitions,
    List<ProviderGuidance> providerGuidance) {
  public AgentToolSelection {
    tools = List.copyOf(tools);
    toolSummaries = List.copyOf(toolSummaries);
    toolDefinitions = List.copyOf(toolDefinitions);
    providerGuidance = providerGuidance == null ? List.of() : List.copyOf(providerGuidance);
  }

  public AgentToolSelection(
      List<Object> tools,
      List<ToolSummary> toolSummaries,
      List<ToolDefinitionSummary> toolDefinitions) {
    this(tools, toolSummaries, toolDefinitions, List.of());
  }

  public record ProviderGuidance(String providerId, String displayName, String guidance) {}

  public record ToolSummary(
      String providerId,
      String toolName,
      String description,
      boolean sideEffecting,
      List<String> policyTags,
      Map<String, String> scope) {
    public ToolSummary {
      policyTags = List.copyOf(policyTags);
      scope = Map.copyOf(scope);
    }
  }

  public record ToolDefinitionSummary(
      String providerId,
      String toolName,
      String description,
      boolean sideEffecting,
      List<String> policyTags,
      Map<String, String> scope,
      Map<String, Object> inputSchema,
      boolean available) {
    public ToolDefinitionSummary {
      policyTags = List.copyOf(policyTags);
      scope = Map.copyOf(scope);
      inputSchema = Map.copyOf(inputSchema);
    }
  }
}
