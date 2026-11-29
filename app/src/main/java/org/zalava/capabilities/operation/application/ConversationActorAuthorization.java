package org.zalava.capabilities.operation.application;

import java.util.UUID;
import org.zalava.api.InvocationContext;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperationException;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountId;

/** Checks the current account against the authority carried by a conversation. */
final class ConversationActorAuthorization {
  private final AccountLifecycle accounts;

  ConversationActorAuthorization(AccountLifecycle accounts) {
    this.accounts = accounts;
  }

  void require(InvocationContext context) {
    if (context.attributes().getOrDefault("permissionPolicyChannel", "").isBlank()
        || context.attributes().getOrDefault("conversationId", "").isBlank()) deny();
    try {
      var account =
          accounts.findById(new AccountId(UUID.fromString(context.actorId()))).orElseThrow();
      if (!account.enabled()
          || account.passwordChangeRequired()
          || !account.role().name().equals(context.attributes().get("accountRole"))) deny();
    } catch (RuntimeException invalid) {
      deny();
    }
  }

  private static void deny() {
    throw new ProviderToolOperationException(
        ProviderToolOperationException.Code.UNSUPPORTED, "Conversation authority denied");
  }
}
