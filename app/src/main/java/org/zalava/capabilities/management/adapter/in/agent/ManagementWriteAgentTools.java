package org.zalava.capabilities.management.adapter.in.agent;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.zalava.assistant.agent.application.ModelBoundary;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations.LifecycleAction;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations.PendingApproval;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations.PermissionDecision;
import tools.jackson.databind.ObjectMapper;

/**
 * Administrator-only, approval-gated module installation, configuration, and lifecycle tools for
 * global chat.
 *
 * <p>These tools never mutate host or module state directly; every request creates a persisted
 * out-of-model approval in Zalava's inline approval card in Chat and returns {@code
 * PENDING_APPROVAL}.
 */
public final class ManagementWriteAgentTools {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String TRUST = "UNTRUSTED_MANAGEMENT_DATA";

  private final ManagementWriteOperations operations;
  private final ModelBoundary boundary;

  public ManagementWriteAgentTools(ManagementWriteOperations operations, ModelBoundary boundary) {
    this.operations = Objects.requireNonNull(operations);
    this.boundary = Objects.requireNonNull(boundary);
  }

  @Tool(
      name = "management_modules_install",
      description =
          "Administrator approval-gated tool: requests installation and enablement of a catalog module version. Always requires explicit out-of-model administrator approval in the inline approval card in Chat before running. Never installs directly; tell the user the approvalRequestId and that a restart will be required after approval.")
  public String requestInstall(
      @ToolParam(description = "Catalog module identifier to install") String moduleId,
      @ToolParam(description = "Release version to install, e.g. 0.1.0-alpha.7") String version) {
    return execute(
        () -> {
          PendingApproval pending = operations.requestInstall(moduleId, version);
          return new PendingResult(
              "PENDING_APPROVAL",
              TRUST,
              pending.approvalRequestId(),
              pending.toolName(),
              pending.moduleId(),
              pending.summary());
        },
        status -> new PendingResult(status, TRUST, "", "management_modules_install", "", ""));
  }

  @Tool(
      name = "management_modules_configure",
      description =
          "Administrator approval-gated tool: requests updating non-secret configuration fields for a loaded module. Validates against the module schema and always requires explicit out-of-model administrator approval in the inline approval card in Chat. Secret fields cannot be set through chat and must be edited in the direct Modules UI.")
  public String requestConfigure(
      @ToolParam(description = "Loaded module identifier to configure") String moduleId,
      @ToolParam(description = "Map of non-secret configuration property names to new values")
          Map<String, Object> values) {
    return execute(
        () -> {
          PendingApproval pending = operations.requestConfigure(moduleId, values);
          return new PendingResult(
              "PENDING_APPROVAL",
              TRUST,
              pending.approvalRequestId(),
              pending.toolName(),
              pending.moduleId(),
              pending.summary());
        },
        status -> new PendingResult(status, TRUST, "", "management_modules_configure", "", ""));
  }

  @Tool(
      name = "management_modules_lifecycle",
      description =
          "Administrator approval-gated tool: requests starting, stopping, or disabling a module (action must be START, STOP, or DISABLE). Always requires explicit out-of-model administrator approval in the inline approval card in Chat. Disabling takes effect after a Zalava restart.")
  public String requestLifecycle(
      @ToolParam(description = "Module identifier") String moduleId,
      @ToolParam(description = "Lifecycle action: START, STOP, or DISABLE") String action) {
    return execute(
        () -> {
          if (action == null || action.isBlank()) {
            throw new IllegalArgumentException("action must be START, STOP, or DISABLE");
          }
          LifecycleAction parsed;
          try {
            parsed = LifecycleAction.valueOf(action.trim().toUpperCase(Locale.ROOT));
          } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("action must be START, STOP, or DISABLE");
          }
          PendingApproval pending = operations.requestLifecycle(moduleId, parsed);
          return new PendingResult(
              "PENDING_APPROVAL",
              TRUST,
              pending.approvalRequestId(),
              pending.toolName(),
              pending.moduleId(),
              pending.summary());
        },
        status -> new PendingResult(status, TRUST, "", "management_modules_lifecycle", "", ""));
  }

  @Tool(
      name = "management_permissions_tool_access",
      description =
          "Administrator approval-gated tool: requests granting, denying, or inheriting member access to a loaded eligible module tool (target is MEMBER_DEFAULT or a MEMBER loginName; decision is ALLOW, DENY, or INHERIT). Always requires explicit out-of-model administrator approval in the inline approval card in Chat. Host-ineligible tools cannot be granted to members.")
  public String requestToolAccess(
      @ToolParam(description = "Module identifier") String moduleId,
      @ToolParam(description = "Provider identifier within the module") String providerId,
      @ToolParam(description = "Tool name within the provider") String toolName,
      @ToolParam(description = "Target: MEMBER_DEFAULT or a MEMBER account loginName")
          String target,
      @ToolParam(description = "Permission decision: ALLOW, DENY, or INHERIT") String decision) {
    return execute(
        () -> {
          PermissionDecision parsed = parseDecision(decision);
          PendingApproval pending =
              operations.requestToolAccess(moduleId, providerId, toolName, target, parsed);
          return new PendingResult(
              "PENDING_APPROVAL",
              TRUST,
              pending.approvalRequestId(),
              pending.toolName(),
              pending.moduleId(),
              pending.summary());
        },
        status ->
            new PendingResult(status, TRUST, "", "management_permissions_tool_access", "", ""));
  }

  @Tool(
      name = "management_permissions_page_access",
      description =
          "Administrator approval-gated tool: requests granting, denying, or inheriting member access to a loaded module web page (target is MEMBER_DEFAULT or a MEMBER loginName; decision is ALLOW, DENY, or INHERIT). Always requires explicit out-of-model administrator approval in the inline approval card in Chat.")
  public String requestPageAccess(
      @ToolParam(description = "Module identifier") String moduleId,
      @ToolParam(description = "Page identifier within the module") String pageId,
      @ToolParam(description = "Target: MEMBER_DEFAULT or a MEMBER account loginName")
          String target,
      @ToolParam(description = "Permission decision: ALLOW, DENY, or INHERIT") String decision) {
    return execute(
        () -> {
          PermissionDecision parsed = parseDecision(decision);
          PendingApproval pending = operations.requestPageAccess(moduleId, pageId, target, parsed);
          return new PendingResult(
              "PENDING_APPROVAL",
              TRUST,
              pending.approvalRequestId(),
              pending.toolName(),
              pending.moduleId(),
              pending.summary());
        },
        status ->
            new PendingResult(status, TRUST, "", "management_permissions_page_access", "", ""));
  }

  private static PermissionDecision parseDecision(String decision) {
    if (decision == null || decision.isBlank()) {
      throw new IllegalArgumentException("decision must be ALLOW, DENY, or INHERIT");
    }
    try {
      return PermissionDecision.valueOf(decision.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("decision must be ALLOW, DENY, or INHERIT");
    }
  }

  private String execute(Supplier<Object> action, Function<String, Object> errorFactory) {
    Object payload;
    try {
      payload = action.get();
    } catch (SecurityException denied) {
      payload = errorFactory.apply("UNAUTHORIZED");
    } catch (IllegalArgumentException invalid) {
      payload =
          new ErrorResult(
              "INVALID_INPUT",
              TRUST,
              invalid.getMessage() == null ? "Invalid input" : invalid.getMessage());
    } catch (RuntimeException failure) {
      payload = errorFactory.apply("UNAVAILABLE");
    }
    return serialize(payload, errorFactory);
  }

  private String serialize(Object payload, Function<String, Object> errorFactory) {
    try {
      return boundary.input(JSON.writeValueAsString(payload));
    } catch (RuntimeException failure) {
      try {
        return JSON.writeValueAsString(errorFactory.apply("UNAVAILABLE"));
      } catch (Exception fallbackFailure) {
        return "{\"status\":\"UNAVAILABLE\"}";
      }
    }
  }

  public record PendingResult(
      String status,
      String trust,
      String approvalRequestId,
      String toolName,
      String moduleId,
      String message) {}

  public record ErrorResult(String status, String trust, String message) {}
}
