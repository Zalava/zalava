package org.zalava.capabilities.management.application.port.out;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.zalava.identity.accounts.domain.Actor;

/** Outbound port for persisting and consuming exact-invocation management approval requests. */
public interface ManagementApprovalGateway {

  String MANAGEMENT_OPERATION_ATTRIBUTE = "managementOperation";

  String createPending(
      Actor actor,
      String conversationId,
      String toolName,
      String description,
      Map<String, Object> canonicalArguments,
      Instant expiresAt);

  Optional<ApprovalRecord> find(String requestId);

  void allowOnce(String requestId);

  void recordOutcome(String requestId, boolean succeeded);

  record ApprovalRecord(
      String requestId,
      String actorId,
      String toolName,
      String decision,
      Instant expiresAt,
      Map<String, Object> arguments,
      Map<String, String> attributes) {
    public ApprovalRecord {
      arguments = Map.copyOf(arguments);
      attributes = Map.copyOf(attributes);
    }
  }
}
