package org.zalava.capabilities.management.adapter.out.approval;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.zalava.api.InvocationContext;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.assistant.agent.AgentRunContext;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.capabilities.management.application.port.out.ManagementApprovalGateway;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.channels.application.InvocationChannelContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Adapts {@link ZalavaToolApprovalRequests} for exact-invocation management approvals. */
public final class ZalavaManagementApprovalGateway implements ManagementApprovalGateway {

  public static final String MANAGEMENT_PROVIDER_ID = "zalava-management";
  public static final String MANAGEMENT_MODULE_ID = "zalava-core";
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

  private final ZalavaToolApprovalRequests approvals;

  public ZalavaManagementApprovalGateway(ZalavaToolApprovalRequests approvals) {
    this.approvals = Objects.requireNonNull(approvals);
  }

  @Override
  public String createPending(
      Actor actor,
      String conversationId,
      String toolName,
      String description,
      Map<String, Object> canonicalArguments,
      Instant expiresAt) {
    Map<String, String> attributes = new LinkedHashMap<>();
    attributes.put("source", "management-chat");
    attributes.put("permissionPolicyChannel", "web");
    attributes.put("accountRole", "ADMIN");
    attributes.put(MANAGEMENT_OPERATION_ATTRIBUTE, "true");
    attributes.put("permissionPolicyExpiresAt", expiresAt.toString());
    if (conversationId != null && !conversationId.isBlank()) {
      attributes.put("conversationId", conversationId);
    }
    AgentRunContext.current()
        .filter(runId -> !runId.isBlank())
        .ifPresent(
            runId -> {
              attributes.put(InvocationChannelContext.RUN_ID, runId);
              attributes.put("agentRunId", runId);
            });
    InvocationContext context =
        new InvocationContext(actor.accountId().toString(), false, attributes);
    ZalavaProvider provider = managementProvider();
    ZalavaToolDescriptor tool =
        new ZalavaToolDescriptor(toolName, description, true, List.of("management"), Map.of());
    JsonNode argsNode = JSON.valueToTree(canonicalArguments);
    ZalavaToolApprovalRequests.Entry entry =
        approvals.create(
            provider,
            tool,
            context,
            argsNode,
            null,
            ZalavaToolApprovalRequests.PolicyBinding.EXACT_INVOCATION);
    return entry.requestId();
  }

  @Override
  public Optional<ApprovalRecord> find(String requestId) {
    try {
      ZalavaToolApprovalRequests.Entry entry = approvals.get(requestId);
      Map<String, Object> args =
          entry.arguments() != null && entry.arguments().isObject()
              ? JSON.convertValue(entry.arguments(), MAP_TYPE)
              : Map.of();
      Instant expiresAt = parseExpiry(entry.attributes().get("permissionPolicyExpiresAt"));
      return Optional.of(
          new ApprovalRecord(
              entry.requestId(),
              entry.actorId(),
              entry.toolName(),
              entry.decision().name(),
              expiresAt,
              args,
              entry.attributes()));
    } catch (ZalavaToolApprovalRequests.NotFoundException missing) {
      return Optional.empty();
    }
  }

  @Override
  public void allowOnce(String requestId) {
    approvals.allowUnscoped(requestId);
  }

  @Override
  public void recordOutcome(String requestId, boolean succeeded) {
    approvals.recordExecutionOutcome(requestId, succeeded);
  }

  private static Instant parseExpiry(String raw) {
    if (raw == null || raw.isBlank()) return null;
    try {
      return Instant.parse(raw);
    } catch (DateTimeParseException ignored) {
      return null;
    }
  }

  private static ZalavaProvider managementProvider() {
    ProviderDescriptor descriptor =
        new ProviderDescriptor(
            MANAGEMENT_PROVIDER_ID,
            MANAGEMENT_MODULE_ID,
            "management",
            "Zalava Management",
            "Host-owned approval-gated management operations",
            "1.0.0",
            ProviderCapabilities.toolsOnly(),
            List.of(),
            Map.of());
    return new ZalavaProvider() {
      @Override
      public ProviderDescriptor descriptor() {
        return descriptor;
      }

      @Override
      public ProviderCapabilities capabilities() {
        return ProviderCapabilities.toolsOnly();
      }

      @Override
      public List<ZalavaToolDescriptor> listTools() {
        return List.of();
      }
    };
  }
}
