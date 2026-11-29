package org.zalava.capabilities.operation.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.zalava.api.InvocationContext;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.AccountRole;

class ConversationActorAuthorizationTest {
  private final AccountLifecycle accounts = mock(AccountLifecycle.class);
  private final UUID id = UUID.randomUUID();
  private final ConversationActorAuthorization authorization =
      new ConversationActorAuthorization(accounts);
  private final InvocationContext actor =
      new InvocationContext(
          id.toString(),
          false,
          Map.of(
              "accountRole", "MEMBER", "permissionPolicyChannel", "web", "conversationId", "one"));

  private void account(boolean enabled, AccountRole role, boolean passwordChange) {
    when(accounts.findById(new AccountId(id)))
        .thenReturn(
            Optional.of(
                new Account(
                    new AccountId(id),
                    "test",
                    "hash",
                    enabled,
                    role,
                    passwordChange,
                    Instant.EPOCH,
                    Instant.EPOCH,
                    0)));
  }

  @Test
  void acceptsAConversationWithCurrentAccountAuthority() {
    account(true, AccountRole.MEMBER, false);
    assertThatCode(() -> authorization.require(actor)).doesNotThrowAnyException();
  }

  @Test
  void rechecksAccountStateForEachAuthorization() {
    account(true, AccountRole.MEMBER, false);
    authorization.require(actor);
    account(false, AccountRole.MEMBER, false);
    assertThatThrownBy(() -> authorization.require(actor)).hasMessageContaining("denied");
  }

  @Test
  void deniesDisabledChangedMissingOrTemporaryAccounts() {
    for (var state :
        List.of(
            new Object[] {false, AccountRole.MEMBER, false},
            new Object[] {true, AccountRole.ADMIN, false},
            new Object[] {true, AccountRole.MEMBER, true})) {
      account((boolean) state[0], (AccountRole) state[1], (boolean) state[2]);
      assertThatThrownBy(() -> authorization.require(actor)).hasMessageContaining("denied");
    }
    when(accounts.findById(new AccountId(id))).thenReturn(Optional.empty());
    assertThatThrownBy(() -> authorization.require(actor)).hasMessageContaining("denied");
    when(accounts.findById(new AccountId(id))).thenThrow(new IllegalStateException("unavailable"));
    assertThatThrownBy(() -> authorization.require(actor)).hasMessageContaining("denied");
  }

  @Test
  void deniesMalformedOrIncompleteConversationAuthority() {
    account(true, AccountRole.MEMBER, false);
    for (var context :
        List.of(
            new InvocationContext("invalid", false, actor.attributes()),
            new InvocationContext(id.toString(), false, Map.of("accountRole", "MEMBER")),
            new InvocationContext(
                id.toString(),
                false,
                Map.of("permissionPolicyChannel", "web", "conversationId", "one")),
            new InvocationContext(
                id.toString(),
                false,
                Map.of(
                    "accountRole",
                    "MEMBER",
                    "permissionPolicyChannel",
                    " ",
                    "conversationId",
                    "one")))) {
      assertThatThrownBy(() -> authorization.require(context)).hasMessageContaining("denied");
    }
  }
}
