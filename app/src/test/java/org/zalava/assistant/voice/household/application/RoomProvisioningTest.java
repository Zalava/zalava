package org.zalava.assistant.voice.household.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.zalava.assistant.voice.household.application.RoomProvisioning.Command;
import org.zalava.assistant.voice.household.application.RoomProvisioning.Kind;
import org.zalava.assistant.voice.household.domain.HouseholdCommand;
import org.zalava.assistant.voice.household.domain.HouseholdScope;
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
}
