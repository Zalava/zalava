package org.zalava.capabilities.management.adapter.in.agent;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.context.ApplicationEventPublisher;
import org.zalava.assistant.agent.application.ModelBoundary;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ModuleConfigurationInspection;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ModuleInspection;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ModulesOverview;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.PermissionSuggestions;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.RolesAndPermissionsInspection;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.modules.runtime.ZalavaToolInvocationAuditEvent;
import tools.jackson.databind.ObjectMapper;

/**
 * Administrator-only, bounded, read-only management inspection tools for global chat.
 *
 * <p>Exposure is role-filtered in {@code AgentRequestTools} and execution is independently
 * re-verified against the authenticated administrator account on every call. Never performs
 * mutations and never reveals secret values.
 */
public final class ManagementInspectionAgentTools {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String TRUST = "UNTRUSTED_MANAGEMENT_DATA";
  private static final String PROVIDER_ID = "zalava-management";
  private static final int MAX_PREVIEW_CHARS = 240;

  private final ManagementInspectionQueries queries;
  private final ModelBoundary boundary;
  private final ActorExecutionContext actors;
  private final ApplicationEventPublisher events;

  public ManagementInspectionAgentTools(
      ManagementInspectionQueries queries, ModelBoundary boundary) {
    this(queries, boundary, null, null);
  }

  public ManagementInspectionAgentTools(
      ManagementInspectionQueries queries,
      ModelBoundary boundary,
      ActorExecutionContext actors,
      ApplicationEventPublisher events) {
    this.queries = Objects.requireNonNull(queries);
    this.boundary = Objects.requireNonNull(boundary);
    this.actors = actors;
    this.events = events;
  }

  @Tool(
      name = "management_modules_list",
      description =
          "Administrator read-only tool: lists installed, loaded, and enabled Zalava modules with runtime and configuration state, and optionally available catalog modules. Read-only; never installs or changes modules.")
  public String listModules(
      @ToolParam(
              description = "Set true to also include available modules from the catalog",
              required = false)
          Boolean includeCatalog) {
    return execute(
        "management_modules_list",
        Map.of("includeCatalog", Boolean.TRUE.equals(includeCatalog)),
        () ->
            new ModulesListResult(
                "OK", TRUST, queries.listModules(Boolean.TRUE.equals(includeCatalog))),
        status -> new ModulesListResult(status, TRUST, null));
  }

  @Tool(
      name = "management_modules_inspect",
      description =
          "Administrator read-only tool: inspects one module's details, runtime/configuration state, installation prerequisites (compatibility, declared permissions, managed services, required configuration fields), services, providers, pages, and catalog releases. Read-only; never installs or changes modules.")
  public String inspectModule(
      @ToolParam(description = "Module identifier to inspect") String moduleId) {
    return execute(
        "management_modules_inspect",
        moduleId == null ? Map.of() : Map.of("moduleId", moduleId),
        () ->
            queries
                .inspectModule(moduleId)
                .map(detail -> new ModuleDetailResult("OK", TRUST, detail))
                .orElseGet(() -> new ModuleDetailResult("NOT_FOUND", TRUST, null)),
        status -> new ModuleDetailResult(status, TRUST, null));
  }

  @Tool(
      name = "management_modules_configuration",
      description =
          "Administrator read-only tool: inspects a loaded module's configuration schema, lifecycle status, pending changes, and configured fields with all secrets masked. Read-only; never modifies configuration or exposes secret values.")
  public String inspectModuleConfiguration(
      @ToolParam(description = "Loaded module identifier whose configuration to inspect")
          String moduleId) {
    return execute(
        "management_modules_configuration",
        moduleId == null ? Map.of() : Map.of("moduleId", moduleId),
        () ->
            queries
                .inspectModuleConfiguration(moduleId)
                .map(config -> new ModuleConfigurationResult("OK", TRUST, config))
                .orElseGet(() -> new ModuleConfigurationResult("NOT_FOUND", TRUST, null)),
        status -> new ModuleConfigurationResult(status, TRUST, null));
  }

  @Tool(
      name = "management_roles_inspect",
      description =
          "Administrator read-only tool: inspects Zalava roles (ADMIN, MEMBER), account counts per role, and module permission definitions including declared permissions and member default access for tools and pages. Read-only; never modifies roles or permissions.")
  public String inspectRolesAndPermissions(
      @ToolParam(
              description = "Optional module identifier to filter module permission definitions",
              required = false)
          String moduleId) {
    return execute(
        "management_roles_inspect",
        moduleId == null || moduleId.isBlank() ? Map.of() : Map.of("moduleId", moduleId),
        () -> new RolesResult("OK", TRUST, queries.inspectRolesAndPermissions(moduleId)),
        status -> new RolesResult(status, TRUST, null));
  }

  @Tool(
      name = "management_permissions_suggest",
      description =
          "Administrator read-only tool: returns advisory-only least-privilege permission recommendations and guided next steps (configuration, start, or restart) for a module based on live runtime state, host eligibility ceiling, and existing member accounts. Never mutates permissions or grants authority.")
  public String suggestPermissions(
      @ToolParam(description = "Module identifier to inspect for permission suggestions")
          String moduleId) {
    return execute(
        "management_permissions_suggest",
        moduleId == null ? Map.of() : Map.of("moduleId", moduleId),
        () ->
            queries
                .suggestPermissions(moduleId)
                .map(suggestions -> new SuggestionsResult("OK", TRUST, suggestions))
                .orElseGet(() -> new SuggestionsResult("NOT_FOUND", TRUST, null)),
        status -> new SuggestionsResult(status, TRUST, null));
  }

  private String execute(
      String toolName,
      Map<String, Object> inputArgs,
      Supplier<Object> action,
      Function<String, Object> errorFactory) {
    long startedNanos = System.nanoTime();
    Object payload;
    boolean success = false;
    String errorType = null;
    String errorMessage = null;
    try {
      payload = action.get();
      success = true;
    } catch (SecurityException denied) {
      errorType = "unauthorized";
      errorMessage = denied.getMessage();
      payload = errorFactory.apply("UNAUTHORIZED");
    } catch (IllegalArgumentException invalid) {
      errorType = "validation";
      errorMessage = invalid.getMessage();
      payload = errorFactory.apply("INVALID_INPUT");
    } catch (RuntimeException failure) {
      errorType = "execution";
      errorMessage = failure.getMessage();
      payload = errorFactory.apply("UNAVAILABLE");
    }
    String serialized = serialize(payload, errorFactory);
    long durationMillis = Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    publishAuditEvent(
        toolName, inputArgs, success, errorType, errorMessage, serialized, durationMillis);
    return serialized;
  }

  private void publishAuditEvent(
      String toolName,
      Map<String, Object> inputArgs,
      boolean success,
      String errorType,
      String errorMessage,
      String serializedResult,
      long durationMillis) {
    if (events == null) return;
    String actorId =
        actors == null
            ? ""
            : actors
                .currentPrincipal()
                .map(principal -> principal.actor().accountId().toString())
                .orElse("");
    String inputJson;
    try {
      inputJson = JSON.writeValueAsString(inputArgs == null ? Map.of() : inputArgs);
    } catch (RuntimeException ignored) {
      inputJson = "{}";
    }
    String preview =
        serializedResult != null && serializedResult.length() > MAX_PREVIEW_CHARS
            ? serializedResult.substring(0, MAX_PREVIEW_CHARS) + "…"
            : serializedResult;
    events.publishEvent(
        new ZalavaToolInvocationAuditEvent(
            PROVIDER_ID,
            toolName,
            actorId,
            Map.of("inputPreview", inputJson),
            true,
            "read",
            List.of("management", "read-only"),
            false,
            success,
            errorType,
            errorMessage,
            preview,
            durationMillis,
            null));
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

  public record ModulesListResult(String status, String trust, ModulesOverview overview) {}

  public record ModuleDetailResult(String status, String trust, ModuleInspection module) {}

  public record ModuleConfigurationResult(
      String status, String trust, ModuleConfigurationInspection configuration) {}

  public record RolesResult(
      String status, String trust, RolesAndPermissionsInspection rolesAndPermissions) {}

  public record SuggestionsResult(String status, String trust, PermissionSuggestions suggestions) {}
}
