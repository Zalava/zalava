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

  PendingApproval requestToolAccess(
      String moduleId,
      String providerId,
      String toolName,
      String target,
      PermissionDecision decision);

  PendingApproval requestPageAccess(
      String moduleId, String pageId, String target, PermissionDecision decision);

  enum LifecycleAction {
    START,
    STOP,
    DISABLE
  }

  enum PermissionDecision {
    ALLOW,
    DENY,
    INHERIT
  }

  record PendingApproval(
      String approvalRequestId, String toolName, String moduleId, String summary) {}
}
