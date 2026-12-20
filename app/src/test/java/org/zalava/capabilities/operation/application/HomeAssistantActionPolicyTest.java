package org.zalava.capabilities.operation.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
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

  @Test
  void acceptsBoundedEntityIdsBatchAndDeniesInvalidOrMixedTargets() {
    var batch = new HashMap<String, Object>();
    batch.put("domain", "light");
    batch.put("action", "turn_off");
    batch.put("entityIds", List.of("light.one", "light.two"));
    assertThatCode(() -> policy.require(batch)).doesNotThrowAnyException();

    var tooMany = new HashMap<>(batch);
    tooMany.put("entityIds", IntStream.range(0, 11).mapToObj(i -> "light.l" + i).toList());
    assertThatThrownBy(() -> policy.require(tooMany)).hasMessageContaining("denied");

    var empty = new HashMap<>(batch);
    empty.put("entityIds", List.of());
    assertThatThrownBy(() -> policy.require(empty)).hasMessageContaining("denied");

    var mixedDomain = new HashMap<>(batch);
    mixedDomain.put("entityIds", List.of("light.one", "switch.two"));
    assertThatThrownBy(() -> policy.require(mixedDomain)).hasMessageContaining("denied");

    var both = new HashMap<>(batch);
    both.put("entityId", "light.one");
    assertThatThrownBy(() -> policy.require(both)).hasMessageContaining("denied");

    var neither = new HashMap<String, Object>();
    neither.put("domain", "light");
    neither.put("action", "turn_off");
    assertThatThrownBy(() -> policy.require(neither)).hasMessageContaining("denied");

    var duplicate = new HashMap<>(batch);
    duplicate.put("entityIds", List.of("light.one", "light.one"));
    assertThatThrownBy(() -> policy.require(duplicate)).hasMessageContaining("denied");

    var nonString = new HashMap<>(batch);
    nonString.put("entityIds", List.of(42));
    assertThatThrownBy(() -> policy.require(nonString)).hasMessageContaining("denied");
  }
}
