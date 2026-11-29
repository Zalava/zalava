package org.zalava.capabilities.operation.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HomeAssistantActionPolicyTest {
  private final HomeAssistantActionPolicy policy = new HomeAssistantActionPolicy();

  private Map<String, Object> action() {
    return new HashMap<>(
        Map.of(
            "domain",
            "light",
            "action",
            "turn_on",
            "entityId",
            "light.room",
            "serviceData",
            Map.of("brightness", 30)));
  }

  @Test
  void acceptsExplicitScopedAction() {
    assertThatCode(() -> policy.require(action())).doesNotThrowAnyException();
  }

  @Test
  void deniesIndirectBulkUnknownAndMismatchedActions() {
    for (var change :
        List.of(
            Map.<String, Object>of("domain", "script"),
            Map.<String, Object>of("action", "unlock"),
            Map.<String, Object>of("entityId", "all"),
            Map.<String, Object>of("entityId", "switch.room"),
            Map.<String, Object>of("serviceData", Map.of("entity_id", "light.other")),
            Map.<String, Object>of(
                "serviceData", Map.of("nested", Map.of("entity_id", "light.other"))),
            Map.<String, Object>of("url", "http://example.com"))) {
      var args = action();
      args.putAll(change);
      assertThatThrownBy(() -> policy.require(args)).hasMessageContaining("denied");
    }
  }
}
