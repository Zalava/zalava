package org.zalava.capabilities.management.application.port.in;

import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;

/** Executes an out-of-model approved management operation after re-verifying server-side state. */
public interface ManagementApprovedExecution {

  boolean handles(String requestId);

  String executeApproved(Actor actor, AccountRole role, String requestId);

  static ManagementApprovedExecution noop() {
    return new ManagementApprovedExecution() {
      @Override
      public boolean handles(String requestId) {
        return false;
      }

      @Override
      public String executeApproved(Actor actor, AccountRole role, String requestId) {
        throw new IllegalStateException("No management execution handler is configured");
      }
    };
  }
}
