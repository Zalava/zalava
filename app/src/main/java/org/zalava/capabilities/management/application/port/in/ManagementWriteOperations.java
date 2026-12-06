package org.zalava.capabilities.management.application.port.in;

import java.util.Map;

/**
 * Administrator-only write operations that create trusted out-of-model approval requests instead of
 * mutating host or module state directly during an LLM turn.
 */
public interface ManagementWriteOperations {

  PendingApproval requestInstall(String moduleId, String version);

  PendingApproval requestConfigure(String moduleId, Map<String, Object> values);

  PendingApproval requestLifecycle(String moduleId, LifecycleAction action);

  enum LifecycleAction {
    START,
    STOP,
    DISABLE
  }

  record PendingApproval(
      String approvalRequestId, String toolName, String moduleId, String summary) {}
}
