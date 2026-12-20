package org.zalava.assistant.voice.household.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.assistant.voice.household.application.RoomProvisioning.Command;
import org.zalava.assistant.voice.household.application.RoomProvisioning.Kind;
import org.zalava.assistant.voice.household.domain.HouseholdCommand;
import org.zalava.assistant.voice.household.domain.HouseholdScope;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Status;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ToolGrant;
import org.zalava.identity.accounts.application.port.out.AccountStore;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;

class RoomProvisioningTest {
  private final AccountStore accounts = mock(AccountStore.class);
  private final RoomProvisioning.Store rooms = mock(RoomProvisioning.Store.class);
  private final RuntimeQueries runtime = mock(RuntimeQueries.class);
  private final Actor actor = new Actor(AccountId.newId());
  private final Account account = mock(Account.class);
  private final Command add =
      new Command(Kind.SHARED_LIST_ADD, "añade al carrito", "items", "append", null, "item");
  private final RoomProvisioning grants =
      new RoomProvisioning(accounts, rooms, runtime, Map.of("add", add));

  @Test
  void requiresCurrentEnabledAdministratorWithCompletedPasswordChange() {
    assertThatThrownBy(() -> grants.issue(null, "room", 0, List.of()))
        .isInstanceOf(RoomProvisioning.Forbidden.class);
    assertForbidden();
    when(accounts.findById(actor.accountId())).thenReturn(Optional.of(account));
    when(account.role()).thenReturn(AccountRole.ADMIN);
    assertForbidden();
    when(account.enabled()).thenReturn(true);
    when(account.passwordChangeRequired()).thenReturn(true);
    assertForbidden();
    when(account.passwordChangeRequired()).thenReturn(false);
    when(account.role()).thenReturn(AccountRole.MEMBER);
    assertForbidden();
    verifyNoInteractions(rooms, runtime);
  }

  private void assertForbidden() {
    assertThatThrownBy(() -> grants.revoke(actor, "room", 1))
        .isInstanceOf(RoomProvisioning.Forbidden.class);
    assertThatThrownBy(() -> grants.issue(actor, "room", 0, List.of()))
        .isInstanceOf(RoomProvisioning.Forbidden.class);
  }

  @Test
  void refusesMalformedRoomNamesUnboundedSelectionsAndUnavailableProviders() {
    when(accounts.findById(actor.accountId())).thenReturn(Optional.of(account));
    when(account.enabled()).thenReturn(true);
    when(account.role()).thenReturn(AccountRole.ADMIN);
    assertThatIllegalArgumentException().isThrownBy(() -> grants.issue(actor, null, 0, List.of()));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "other/room", 0, List.of()));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "room", -1, List.of()));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "room", Long.MAX_VALUE, List.of()));
    assertThatIllegalArgumentException().isThrownBy(() -> grants.issue(actor, "room", 0, null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "room", 0, Collections.singletonList(null)));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "room", 0, Collections.nCopies(129, "add")));
    assertThatIllegalArgumentException().isThrownBy(() -> grants.revoke(actor, "room", 0));
    assertThatThrownBy(() -> grants.issue(actor, "room", 0, List.of("add")))
        .isInstanceOf(RoomProvisioning.Conflict.class);
    verifyNoInteractions(rooms);
    assertThatThrownBy(() -> grants.issue(actor, "room", 9, List.of()))
        .isInstanceOf(RoomProvisioning.Conflict.class);
    assertThatThrownBy(() -> grants.revoke(actor, "room", 9))
        .isInstanceOf(RoomProvisioning.Conflict.class);
  }

  @Test
  void deviceCannotUseSpokenTargetsAndListContentCannotOverrideFixedFields() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new Command(Kind.DEVICE, "single", "p", "op", Map.of("target", "lamp"), null));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new Command(Kind.DEVICE, "switch on", "", "op", Map.of("target", "lamp"), null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new Command(null, "say this", "p", "op", null, null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new Command(Kind.DEVICE, "say this", "p", "op", null, null));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new Command(Kind.DEVICE, "say this", "p", "op", Map.of("id", "lamp"), "name"));
    for (String name : List.of(" ", "id")) {
      assertThatIllegalArgumentException()
          .isThrownBy(
              () ->
                  new Command(
                      Kind.SHARED_LIST_ADD, "say this", "p", "op", Map.of("id", "list"), name));
    }
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new Command(Kind.SHARED_LIST_ADD, "say this", "p", "op", null, null));
    var rule = add.rule(UUID.randomUUID());
    assertThat(grants.configured(rule)).isTrue();
    var scope = new HouseholdScope("room", 1, HouseholdScope.Status.ACTIVE, List.of(rule));
    assertThat(HouseholdCommand.resolve(scope, "Añade al carrito café.").orElseThrow().arguments())
        .containsExactlyEntriesOf(Map.of("item", "café"));
    assertThat(HouseholdCommand.resolve(scope, "añade al carrito " + "a".repeat(97))).isEmpty();
    assertThat(HouseholdCommand.resolve(scope, null)).isEmpty();
    assertThat(HouseholdCommand.resolve(scope, "a".repeat(513))).isEmpty();
    assertThat(
            HouseholdCommand.resolve(
                new HouseholdScope("room", 2, HouseholdScope.Status.REVOKED, List.of(rule)),
                "Añade al carrito café"))
        .isEmpty();
  }

  @Test
  void provisionsConversationAndEligibleBoundToolsAndExcludesBlockedTools() {
    when(accounts.findById(actor.accountId())).thenReturn(Optional.of(account));
    when(account.enabled()).thenReturn(true);
    when(account.role()).thenReturn(AccountRole.ADMIN);

    UUID binding = UUID.randomUUID();
    var safeProvider = mock(ZalavaProvider.class);
    when(safeProvider.descriptor())
        .thenReturn(
            new ProviderDescriptor(
                "items",
                "items-mod",
                "items",
                "Items",
                "Shared items",
                "1.0",
                ProviderCapabilities.toolsOnly(),
                List.of("household"),
                Map.of("list", "shared")));
    when(safeProvider.capabilities()).thenReturn(ProviderCapabilities.toolsOnly());
    when(safeProvider.listTools())
        .thenReturn(
            List.of(
                new ZalavaToolDescriptor("list_items", "Read items", false),
                new ZalavaToolDescriptor(
                    "admin_reset", "Reset", true, List.of("admin"), Map.of())));

    var blockedProvider = mock(ZalavaProvider.class);
    when(blockedProvider.descriptor())
        .thenReturn(
            new ProviderDescriptor(
                "fs",
                "fs-mod",
                "filesystem-root",
                "Files",
                "Files",
                "1.0",
                ProviderCapabilities.toolsOnly(),
                List.of("filesystem"),
                Map.of("root", "/tmp")));
    when(blockedProvider.capabilities()).thenReturn(ProviderCapabilities.toolsOnly());
    when(blockedProvider.listTools())
        .thenReturn(List.of(new ZalavaToolDescriptor("read_file", "Read", false)));

    when(runtime.providers()).thenReturn(List.of(safeProvider, blockedProvider));
    when(runtime.withBoundProvider(eq("items"), any()))
        .thenAnswer(
            inv -> {
              BiFunction<UUID, ZalavaProvider, Object> fn = inv.getArgument(1);
              return Optional.ofNullable(fn.apply(binding, safeProvider));
            });
    when(runtime.withBoundProvider(eq("fs"), any()))
        .thenAnswer(
            inv -> {
              BiFunction<UUID, ZalavaProvider, Object> fn = inv.getArgument(1);
              return Optional.ofNullable(fn.apply(binding, blockedProvider));
            });
    when(runtime.withBoundProvider(eq("missing"), any())).thenReturn(Optional.empty());

    var options = grants.options(actor);
    assertThat(options)
        .extracting(RoomProvisioning.Option::name)
        .containsExactly("conversation", "add", "tool:items/list_items");

    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "room", 0, List.of("conversation", "conversation")));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "room", 0, List.of("tool:bad")));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "room", 0, List.of("tool:items/a/b")));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "room", 0, List.of("tool:items/admin_reset")));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> grants.issue(actor, "room", 0, List.of("tool:fs/read_file")));
    assertThatThrownBy(() -> grants.issue(actor, "room", 0, List.of("tool:missing/op")))
        .isInstanceOf(RoomProvisioning.Conflict.class);
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new Command(Kind.CONVERSATION, "ask anything", "p", "op", Map.of(), null));

    grants.issue(actor, "room", 0, List.of("conversation", "tool:items/list_items"));
    var captor = ArgumentCaptor.forClass(HouseholdScope.class);
    verify(rooms).create(captor.capture(), any());
    var saved = captor.getValue();
    assertThat(saved.conversational()).isTrue();
    assertThat(saved.toolGrants())
        .containsExactly(new ToolGrant("items", binding, "list_items", false));

    when(rooms.list())
        .thenReturn(
            List.of(
                new HouseholdScope("room", 1, Status.ACTIVE, List.of(), true, saved.toolGrants())));
    assertThat(grants.rooms(actor).getFirst().commands())
        .containsExactly("conversation", "tool:items/list_items");
  }
}
