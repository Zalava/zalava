package org.zalava.capabilities.operation.application.port.out;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.zalava.api.InvocationContext;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.capabilities.operation.application.model.ToolApproval;
import org.zalava.tasks.domain.TaskReference;

public interface ToolApprovalPort {

  ToolApproval create(
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      InvocationContext context,
      String argumentsJson,
      TaskReference taskReference);

  /** Create an approval whose durable policy applies only to this exact invocation. */
  default ToolApproval createExactInvocation(
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      InvocationContext context,
      String argumentsJson,
      TaskReference taskReference) {
    throw new UnsupportedOperationException("Exact-invocation approval unavailable");
  }

  /** The generation is supplied by the host catalog, never by invocation attributes. */
  default ToolApproval createExactInvocation(
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      InvocationContext context,
      String argumentsJson,
      TaskReference taskReference,
      UUID providerGeneration) {
    if (providerGeneration != null)
      throw new UnsupportedOperationException("Provider-generation binding unavailable");
    return createExactInvocation(provider, tool, context, argumentsJson, taskReference);
  }

  Optional<ToolApproval> consumeDecision(
      TaskReference taskReference, String providerId, String toolName, String argumentsJson);

  Optional<ToolApproval> findUnscopedDecision(
      String actorId, String providerId, String toolName, String argumentsJson);

  default Optional<ToolApproval> findScopedDecision(
      InvocationContext context,
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      String argumentsJson) {
    return Optional.empty();
  }

  /** Find a decision belonging to this exact direct-chat run, never an earlier turn. */
  default Optional<ToolApproval> findDirectChatDecision(
      InvocationContext context, String providerId, String toolName, String argumentsJson) {
    return Optional.empty();
  }

  Optional<ToolApproval> findAllowedToolPolicy(
      String actorId, String providerId, String toolName, Map<String, String> providerScope);

  /** Resolves a durable policy using the complete Zalava invocation authority. */
  default Optional<ToolApproval> findAllowedToolPolicy(
      InvocationContext context, ZalavaProvider provider, ZalavaToolDescriptor tool) {
    return findAllowedToolPolicy(
        context.actorId(),
        provider.descriptor().providerId(),
        tool.name(),
        provider.descriptor().scope());
  }

  default boolean isScopedPolicyActive(
      String requestId,
      InvocationContext context,
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      Map<String, Object> arguments) {
    return false;
  }

  default Optional<ToolApproval> findAllowedToolPolicy(
      InvocationContext context,
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      String argumentsJson) {
    return Optional.empty();
  }

  default Optional<ToolApproval> consumeChatReadDecision(
      InvocationContext context,
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      String argumentsJson) {
    return Optional.empty();
  }

  default ToolApproval approveChatRead(String requestId) {
    throw new UnsupportedOperationException("Read approval unavailable");
  }

  /** Persist the outcome of an already-claimed approval; absence means unknown. */
  void recordExecutionOutcome(String requestId, boolean succeeded);

  ToolApproval allowUnscoped(String requestId);

  ToolApproval get(String requestId);

  ToolApproval allowUnscopedTool(String requestId);

  ToolApproval denyUnscoped(String requestId);

  final class ApprovalNotFoundException extends RuntimeException {
    public ApprovalNotFoundException(String requestId) {
      super(requestId);
    }
  }

  final class ApprovalConflictException extends RuntimeException {
    public ApprovalConflictException(String requestId) {
      super(requestId);
    }
  }
}
