package org.zalava.capabilities.operation.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** The actor, provider and exact invocation to which an approval is bound. */
public record ApprovalBinding(
    String actorId,
    String moduleId,
    Map<String, String> providerScope,
    String role,
    String conversationId,
    Map<String, Object> arguments,
    UUID providerGeneration) {
  public ApprovalBinding(
      String actorId,
      String moduleId,
      Map<String, String> providerScope,
      String role,
      String conversationId,
      Map<String, Object> arguments) {
    this(actorId, moduleId, providerScope, role, conversationId, arguments, null);
  }

  public ApprovalBinding {
    providerScope = Collections.unmodifiableMap(new LinkedHashMap<>(providerScope));
    arguments = Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
  }

  public boolean matches(ApprovalBinding invocation) {
    return invocation != null
        && actorId != null
        && moduleId != null
        && Objects.equals(actorId, invocation.actorId)
        && Objects.equals(moduleId, invocation.moduleId)
        && providerScope.equals(invocation.providerScope)
        && Objects.equals(role, invocation.role)
        && Objects.equals(conversationId, invocation.conversationId)
        && arguments.equals(invocation.arguments)
        && (providerGeneration == null || providerGeneration.equals(invocation.providerGeneration));
  }
}
