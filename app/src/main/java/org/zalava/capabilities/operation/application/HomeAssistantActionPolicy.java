package org.zalava.capabilities.operation.application;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperationException;

/** Host-owned boundary for dynamic Home Assistant side effects. */
final class HomeAssistantActionPolicy {
  private static final Map<String, Set<String>> ACTIONS =
      Map.of(
          "light", Set.of("turn_on", "turn_off", "toggle"),
          "switch", Set.of("turn_on", "turn_off", "toggle"),
          "fan", Set.of("turn_on", "turn_off", "toggle", "set_percentage"),
          "climate", Set.of("turn_on", "turn_off", "set_temperature", "set_hvac_mode"),
          "cover", Set.of("open_cover", "close_cover", "stop_cover", "set_cover_position"),
          "media_player",
              Set.of(
                  "turn_on",
                  "turn_off",
                  "toggle",
                  "volume_set",
                  "volume_up",
                  "volume_down",
                  "media_play",
                  "media_pause",
                  "media_stop"));
  private static final Set<String> TARGET_KEYS =
      Set.of("entity_id", "area_id", "device_id", "floor_id", "label_id", "target");

  static boolean applies(ZalavaProvider provider, ZalavaToolDescriptor tool) {
    return "zalava-module-home-assistant".equals(provider.descriptor().moduleId())
        && "home_assistant_execute_action".equals(tool.name());
  }

  private static final int MAX_BATCH_ENTITIES = 10;
  private static final String ENTITY_PATTERN = "[a-z0-9_]{1,128}\\.[a-z0-9_]{1,128}";
  private static final Set<String> ALLOWED_KEYS =
      Set.of("domain", "action", "entityId", "entityIds", "serviceData", "returnResponse");

  void require(Map<String, Object> args) {
    if (!ALLOWED_KEYS.containsAll(args.keySet())) deny();
    Object domain = args.get("domain"), action = args.get("action");
    if (!(domain instanceof String) || !(action instanceof String)) deny();
    String d = (String) domain;
    String a = (String) action;
    if (!ACTIONS.containsKey(d) || !ACTIONS.get(d).contains(a)) deny();
    boolean hasSingle = args.containsKey("entityId");
    boolean hasBatch = args.containsKey("entityIds");
    if (hasSingle == hasBatch) deny();
    if (hasSingle) {
      if (!(args.get("entityId") instanceof String e) || !validEntity(e, d)) deny();
    } else {
      Object rawIds = args.get("entityIds");
      if (!(rawIds instanceof List<?> ids) || ids.isEmpty() || ids.size() > MAX_BATCH_ENTITIES) {
        deny();
      }
      Set<String> seen = new HashSet<>();
      for (Object item : (List<?>) rawIds) {
        if (!(item instanceof String e) || !validEntity(e, d) || !seen.add(e)) deny();
      }
    }
    Object data = args.getOrDefault("serviceData", Map.of());
    if (!(data instanceof Map<?, ?> map)
        || map.entrySet().stream()
            .anyMatch(
                entry ->
                    !(entry.getKey() instanceof String)
                        || TARGET_KEYS.contains(entry.getKey())
                        || !(entry.getValue() instanceof String
                            || entry.getValue() instanceof Number
                            || entry.getValue() instanceof Boolean))) deny();
    if (args.containsKey("returnResponse") && !(args.get("returnResponse") instanceof Boolean))
      deny();
  }

  private static boolean validEntity(String entityId, String domain) {
    return entityId.matches(ENTITY_PATTERN) && entityId.startsWith(domain + ".");
  }

  private static void deny() {
    throw new ProviderToolOperationException(
        ProviderToolOperationException.Code.UNSUPPORTED,
        "Home Assistant action denied by host policy");
  }
}
