package org.zalava.assistant.voice.household.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;

class HouseholdRoomToolPolicyTest {
  @Test
  void allowsScopedNonBlockedProvidersAndRejectsPrivilegedOrMalformedTools() {
    var safe =
        provider(
            "items-provider",
            "items",
            List.of("household", "local"),
            Map.of("list", "household"),
            ProviderCapabilities.toolsOnly());
    var safeTool = new ZalavaToolDescriptor("list_items", "List items", false);
    assertThat(HouseholdRoomToolPolicy.eligible(safe, safeTool)).isTrue();
    assertThat(HouseholdRoomToolPolicy.eligible(null, safeTool)).isFalse();
    assertThat(HouseholdRoomToolPolicy.eligible(safe, null)).isFalse();

    for (String blockedType :
        List.of(
            "filesystem-root",
            "web-browser",
            "docker",
            "mcp-service",
            "tasks",
            "host-read",
            "host-callback")) {
      var blocked =
          provider(
              "p",
              blockedType,
              List.of("safe"),
              Map.of("scope", "one"),
              ProviderCapabilities.toolsOnly());
      assertThat(HouseholdRoomToolPolicy.eligible(blocked, safeTool)).as(blockedType).isFalse();
    }

    for (String blockedTag :
        List.of("admin", "shell", "untrusted", "broad-access", "filesystem", "DOCKER")) {
      var providerBlocked =
          provider(
              "p",
              "devices",
              List.of(blockedTag),
              Map.of("scope", "one"),
              ProviderCapabilities.toolsOnly());
      assertThat(HouseholdRoomToolPolicy.eligible(providerBlocked, safeTool))
          .as("provider:" + blockedTag)
          .isFalse();
      var toolBlocked =
          new ZalavaToolDescriptor("run", "desc", true, List.of(blockedTag), Map.of());
      assertThat(HouseholdRoomToolPolicy.eligible(safe, toolBlocked))
          .as("tool:" + blockedTag)
          .isFalse();
    }

    var emptyScope =
        provider("p", "devices", List.of("safe"), Map.of(), ProviderCapabilities.toolsOnly());
    assertThat(HouseholdRoomToolPolicy.eligible(emptyScope, safeTool)).isFalse();

    var noTools =
        provider(
            "p",
            "devices",
            List.of("safe"),
            Map.of("k", "v"),
            new ProviderCapabilities(false, true, false, false, false, false, false, false));
    assertThat(HouseholdRoomToolPolicy.eligible(noTools, safeTool)).isFalse();

    var nullDescriptor = mock(ZalavaProvider.class);
    assertThat(HouseholdRoomToolPolicy.eligible(nullDescriptor, safeTool)).isFalse();

    var safeDescriptor = safe.descriptor();
    var nullCaps = mock(ZalavaProvider.class);
    when(nullCaps.descriptor()).thenReturn(safeDescriptor);
    assertThat(HouseholdRoomToolPolicy.eligible(nullCaps, safeTool)).isFalse();

    for (String badName : Arrays.asList(" ", "bad*", "bad\nname", " lead", "a".repeat(201))) {
      var badTool = new ZalavaToolDescriptor(badName, "desc", false);
      assertThat(HouseholdRoomToolPolicy.eligible(safe, badTool)).as(badName).isFalse();
    }
    var emptyTagTool = new ZalavaToolDescriptor("ok_tool", "desc", false, List.of(), Map.of());
    assertThat(HouseholdRoomToolPolicy.eligible(safe, emptyTagTool)).isTrue();
  }

  private static ZalavaProvider provider(
      String id,
      String type,
      List<String> tags,
      Map<String, String> scope,
      ProviderCapabilities caps) {
    var provider = mock(ZalavaProvider.class);
    when(provider.descriptor())
        .thenReturn(
            new ProviderDescriptor(id, "mod", type, "Name", "Desc", "1.0", caps, tags, scope));
    when(provider.capabilities()).thenReturn(caps);
    return provider;
  }
}
