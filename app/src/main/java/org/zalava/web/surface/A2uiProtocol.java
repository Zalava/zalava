package org.zalava.web.surface;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Typed constants and deterministic message builders for Zalava's A2UI Protocol 1.0 trusted surface
 * catalog.
 */
public final class A2uiProtocol {

  public static final String PROTOCOL_VERSION = "1.0";
  public static final String CATALOG_ID = "https://zalava.org/catalog/v1";
  public static final String COMPONENT_MODULE_CONFIG_FORM = "ZalavaModuleConfigForm";
  public static final String COMPONENT_MODULE_LIST = "ZalavaModuleListSurface";
  public static final String COMPONENT_ROLE_PERMISSIONS = "ZalavaRolePermissionSurface";
  public static final String COMPONENT_ACCOUNTS = "ZalavaAccountsSurface";
  public static final String COMPONENT_JOBS = "ZalavaJobsSurface";
  public static final String COMPONENT_OPERATIONS = "ZalavaOperationsSurface";
  public static final String COMPONENT_MODULE_DECLARATIVE = "ZalavaModuleDeclarativeSurface";
  public static final String ROOT_COMPONENT_ID = "root";

  private A2uiProtocol() {}

  public enum SurfaceKind {
    MODULE_LIST("module-list", COMPONENT_MODULE_LIST, "/modules/surface", "/modules"),
    MODULE_CONFIGURATION(
        "module-configuration",
        COMPONENT_MODULE_CONFIG_FORM,
        "/modules/{moduleId}/configure-surface",
        "/modules/{moduleId}"),
    ROLE_PERMISSIONS(
        "role-permissions",
        COMPONENT_ROLE_PERMISSIONS,
        "/zalava/accounts/permissions/surface",
        "/zalava/accounts/permissions"),
    ACCOUNTS("accounts", COMPONENT_ACCOUNTS, "/zalava/accounts/surface", "/zalava/accounts"),
    JOBS_OVERVIEW("jobs-overview", COMPONENT_JOBS, "/jobs/surface", "/jobs"),
    OPERATIONS_OVERVIEW(
        "operations-overview", COMPONENT_OPERATIONS, "/monitoring/surface", "/monitoring"),
    MODULE_DECLARATIVE(
        "module-declarative",
        COMPONENT_MODULE_DECLARATIVE,
        "/modules/{moduleId}/surfaces/{surfaceId}",
        "/modules/{moduleId}");

    private final String wireValue;
    private final String componentName;
    private final String directPath;
    private final String fallbackPath;

    SurfaceKind(String wireValue, String componentName, String directPath, String fallbackPath) {
      this.wireValue = wireValue;
      this.componentName = componentName;
      this.directPath = directPath;
      this.fallbackPath = fallbackPath;
    }

    public String wireValue() {
      return wireValue;
    }

    public String componentName() {
      return componentName;
    }

    public String directPath() {
      return directPath;
    }

    public String fallbackPath() {
      return fallbackPath;
    }
  }

  public enum ActionType {
    SAVE_MODULE_CONFIGURATION("save_module_configuration"),
    DISCARD_MODULE_CONFIGURATION("discard_module_configuration"),
    MODULE_LIFECYCLE("module_lifecycle"),
    SAVE_PERMISSIONS("save_permissions"),
    UPDATE_TOOL_ACCESS("update_tool_access"),
    UPDATE_TOOL_CONFIRMATION("update_tool_confirmation"),
    UPDATE_PAGE_ACCESS("update_page_access"),
    UPDATE_ACCOUNT_STATUS("update_account_status"),
    UPDATE_ACCOUNT_ROLE("update_account_role"),
    RESET_ACCOUNT_PASSWORD("reset_account_password"),
    MODULE_DECLARATIVE_ACTION("module_declarative_action");

    private final String wireValue;

    ActionType(String wireValue) {
      this.wireValue = wireValue;
    }

    public String wireValue() {
      return wireValue;
    }

    public static ActionType fromWireValue(String value) {
      if (value == null) return null;
      for (ActionType type : values()) {
        if (type.wireValue.equals(value)) {
          return type;
        }
      }
      return null;
    }
  }

  public enum LifecycleCommand {
    START("start"),
    STOP("stop"),
    DISABLE("disable");

    private final String wireValue;

    LifecycleCommand(String wireValue) {
      this.wireValue = wireValue;
    }

    public String wireValue() {
      return wireValue;
    }

    public static LifecycleCommand fromWireValue(String value) {
      if (value == null) return null;
      for (LifecycleCommand cmd : values()) {
        if (cmd.wireValue.equalsIgnoreCase(value.trim())) {
          return cmd;
        }
      }
      return null;
    }
  }

  public static Map<String, Object> createSurfaceMessage(String surfaceId) {
    Map<String, Object> createSurface = new LinkedHashMap<>();
    createSurface.put("surfaceId", surfaceId);
    createSurface.put("catalogId", CATALOG_ID);
    Map<String, Object> envelope = new LinkedHashMap<>();
    envelope.put("version", PROTOCOL_VERSION);
    envelope.put("createSurface", createSurface);
    return Map.copyOf(envelope);
  }

  public static Map<String, Object> updateComponentsMessage(
      String surfaceId, List<Map<String, Object>> components) {
    Map<String, Object> update = new LinkedHashMap<>();
    update.put("surfaceId", surfaceId);
    update.put("components", List.copyOf(components));
    Map<String, Object> envelope = new LinkedHashMap<>();
    envelope.put("version", PROTOCOL_VERSION);
    envelope.put("updateComponents", update);
    return Map.copyOf(envelope);
  }

  public record SurfaceDescriptor(
      String kind,
      String title,
      String description,
      String componentName,
      String directPath,
      String fallbackPath,
      boolean administratorOnly) {}

  public record SurfaceEnvelope(
      String surfaceId,
      String catalogId,
      String protocolVersion,
      String moduleId,
      String expiresAt,
      List<Map<String, Object>> messages) {
    public SurfaceEnvelope {
      messages = List.copyOf(messages);
    }
  }
}
