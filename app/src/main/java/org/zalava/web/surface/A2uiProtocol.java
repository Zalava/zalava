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
  public static final String ROOT_COMPONENT_ID = "root";

  private A2uiProtocol() {}

  public enum ActionType {
    SAVE_MODULE_CONFIGURATION("save_module_configuration");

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
