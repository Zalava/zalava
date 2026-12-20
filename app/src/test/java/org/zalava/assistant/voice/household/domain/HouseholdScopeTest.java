package org.zalava.assistant.voice.household.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Exact;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Field;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ObjectFields;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Rule;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Status;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Text;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ToolGrant;

class HouseholdScopeTest {
  private final UUID generation = UUID.randomUUID();
  private final Rule light =
      new Rule(
          "enciende la luz",
          "provider",
          generation,
          "action",
          new ObjectFields(
              Map.of(
                  "domain", new Field(true, new Exact("light")),
                  "target", new Field(true, new Exact("light.living_room")),
                  "data",
                      new Field(
                          false,
                          new ObjectFields(
                              Map.of("brightness", new Field(true, new Exact(50))))))));
  private final Rule shopping =
      new Rule(
          "añade a la lista",
          "list-provider",
          generation,
          "add",
          new ObjectFields(
              Map.of(
                  "list", new Field(true, new Exact("household")),
                  "item", new Field(true, new Text(32)))));
  private final HouseholdScope scope =
      new HouseholdScope("living-room", 1, Status.ACTIVE, List.of(light, shopping));

  @Test
  void resolvesOnlyCompleteUnambiguousCommandsAndBoundsFreeText() {
    assertThat(HouseholdCommand.resolve(scope, "Enciende la luz.").orElseThrow().arguments())
        .containsExactlyInAnyOrderEntriesOf(
            Map.of("domain", "light", "target", "light.living_room"));
    assertThat(HouseholdCommand.resolve(scope, "Añade a la lista café.").orElseThrow().arguments())
        .containsExactlyInAnyOrderEntriesOf(Map.of("list", "household", "item", "café"));
    assertThat(
            HouseholdCommand.resolve(scope, " ¡Añade\t a la lista, café! ")
                .orElseThrow()
                .arguments())
        .containsExactlyInAnyOrderEntriesOf(Map.of("list", "household", "item", "café"));
    assertThat(HouseholdCommand.normalize(" ¡Hola! ")).isEqualTo("hola");
    assertThat(HouseholdCommand.normalize(null)).isEmpty();
    for (String invalid :
        List.of(
            "sí",
            "sí, enciende la luz",
            "no enciendas la luz",
            "enciende la luz y abre la puerta",
            "añade a la lista",
            "añade a la lista " + "x".repeat(33)))
      assertThat(HouseholdCommand.resolve(scope, invalid)).isEmpty();
    assertThat(
            HouseholdCommand.resolve(
                new HouseholdScope("room", 1, Status.ACTIVE, List.of(light, light)),
                "enciende la luz"))
        .isEmpty();
  }

  @Test
  void matchesPhrasesAccentInsensitivelyWhilePreservingFreeTextAccents() {
    var lounge =
        new Rule(
            "enciende la luz del salón",
            "provider",
            generation,
            "action",
            new ObjectFields(
                Map.of(
                    "domain", new Field(true, new Exact("light")),
                    "target", new Field(true, new Exact("light.living_room")))));
    var accentedScope =
        new HouseholdScope("living-room", 1, Status.ACTIVE, List.of(lounge, shopping));

    assertThat(
            HouseholdCommand.resolve(accentedScope, "Enciende la luz del salon.")
                .orElseThrow()
                .arguments())
        .containsExactlyInAnyOrderEntriesOf(
            Map.of("domain", "light", "target", "light.living_room"));
    assertThat(
            HouseholdCommand.resolve(accentedScope, "Anade a la lista café.")
                .orElseThrow()
                .arguments())
        .containsExactlyInAnyOrderEntriesOf(Map.of("list", "household", "item", "café"));
  }

  @Test
  void permitsOnlyTheConfiguredProviderGenerationOperationTargetAndArguments() {
    var args =
        Map.of("domain", "light", "target", "light.living_room", "data", Map.of("brightness", 50L));
    assertThat(scope.allows("provider", generation, "action", args)).isTrue();
    assertThat(scope.allows("provider", UUID.randomUUID(), "action", args)).isFalse();
    assertThat(scope.allows("other", generation, "action", args)).isFalse();
    assertThat(scope.allows("provider", generation, "other", args)).isFalse();
    assertThat(
            scope.allows(
                "provider",
                generation,
                "action",
                Map.of("domain", "light", "target", "light.bedroom")))
        .isFalse();
    assertThat(
            scope.allows(
                "provider",
                generation,
                "action",
                Map.of("domain", "light", "target", "light.living_room", "extra", true)))
        .isFalse();
    assertThat(
            scope.allows(
                "provider",
                generation,
                "action",
                Map.of(
                    "domain",
                    "light",
                    "target",
                    "light.living_room",
                    "data",
                    Map.of("brightness", 50, "target", "lock.front"))))
        .isFalse();
  }

  @Test
  void permitsBoundedSharedListTextButNotOtherListsOrControlInput() {
    assertThat(
            scope.allows(
                "list-provider", generation, "add", Map.of("list", "household", "item", "leche")))
        .isTrue();
    assertThat(
            scope.allows(
                "list-provider", generation, "add", Map.of("list", "private", "item", "leche")))
        .isFalse();
    assertThat(
            scope.allows(
                "list-provider", generation, "add", Map.of("list", "household", "item", "a\nb")))
        .isFalse();
    assertThat(
            scope.allows(
                "list-provider", generation, "add", Map.of("list", "household", "item", " ")))
        .isFalse();
    assertThat(
            scope.allows(
                "list-provider",
                generation,
                "add",
                Map.of("list", "household", "item", "x".repeat(33))))
        .isFalse();
  }

  @Test
  void revokedScopeMissingArgumentsAndMalformedPoliciesFailClosed() {
    var revoked = new HouseholdScope("living-room", 2, Status.REVOKED, List.of(light));
    assertThat(
            revoked.allows(
                "provider",
                generation,
                "action",
                Map.of("domain", "light", "target", "light.living_room")))
        .isFalse();
    assertThat(scope.allows("provider", generation, "action", Map.of("domain", "light"))).isFalse();
    assertThat(scope.allows("provider", null, "action", Map.of())).isFalse();
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new Rule("enciende la luz", "*", generation, "action", new ObjectFields(Map.of())));
    assertThatIllegalArgumentException().isThrownBy(() -> new Text(0));
    assertThatIllegalArgumentException().isThrownBy(() -> new Exact(Double.NaN));
  }

  @Test
  void toolGrantsAndConversationFlagsMatchStrictlyAndDetectBareConfirmations() {
    var grant = new ToolGrant("provider", generation, "list_items", false);
    var active = new HouseholdScope("room", 1, Status.ACTIVE, List.of(), false, List.of(grant));
    assertThat(active.supportsConversation()).isTrue();
    assertThat(active.allowsTool("provider", generation, "list_items", false)).isTrue();
    assertThat(active.allowsTool("provider", generation, "list_items", true)).isFalse();
    assertThat(active.allowsTool("provider", UUID.randomUUID(), "list_items", false)).isFalse();
    assertThat(active.allowsTool("other", generation, "list_items", false)).isFalse();
    assertThat(active.allowsTool("provider", generation, "other", false)).isFalse();
    assertThat(active.allowsTool("provider", null, "list_items", false)).isFalse();

    var convOnly = new HouseholdScope("room", 1, Status.ACTIVE, List.of(), true, List.of());
    assertThat(convOnly.supportsConversation()).isTrue();
    var none = new HouseholdScope("room", 1, Status.ACTIVE, List.of());
    assertThat(none.supportsConversation()).isFalse();
    var revoked = new HouseholdScope("room", 2, Status.REVOKED, List.of(), true, List.of(grant));
    assertThat(revoked.supportsConversation()).isFalse();
    assertThat(revoked.allowsTool("provider", generation, "list_items", false)).isFalse();

    assertThatIllegalArgumentException()
        .isThrownBy(() -> new ToolGrant("*", generation, "list_items", false));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new ToolGrant("provider", generation, " ", false));

    for (String confirm :
        List.of("Sí", "si.", "yes!", "OK", "okay", "vale", "¡Confirmo!", "aprueba", "Approve")) {
      assertThat(HouseholdCommand.isBareConfirmation(confirm)).as(confirm).isTrue();
    }
    for (String normal :
        Arrays.asList(null, "", "   ", "sí, enciende la luz", "hola", "qué hora es")) {
      assertThat(HouseholdCommand.isBareConfirmation(normal)).as(String.valueOf(normal)).isFalse();
    }
  }
}
