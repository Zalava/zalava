package org.zalava.capabilities.operation.application;

import java.util.Map;
import java.util.UUID;
import org.zalava.api.InvocationContext;
import org.zalava.api.ZalavaProvider;
import org.zalava.capabilities.operation.application.model.ToolApproval;
import org.zalava.capabilities.operation.application.port.out.ProviderCatalog;
import org.zalava.capabilities.operation.application.port.out.ToolArgumentDecoder;
import org.zalava.capabilities.operation.domain.ApprovalBinding;

/** Compares a selected approval's binding; caller still selects and authorizes the tool. */
final class ExactApprovalBindingMatcher {
  private final ProviderCatalog providers;
  private final ToolArgumentDecoder decoder;

  ExactApprovalBindingMatcher(ProviderCatalog providers, ToolArgumentDecoder decoder) {
    this.providers = providers;
    this.decoder = decoder;
  }

  boolean matches(
      ToolApproval approval,
      ZalavaProvider provider,
      InvocationContext context,
      Map<String, Object> arguments) {
    UUID generation = providers.generationOf(provider).orElse(null);
    if (generation == null) return false;
    var recorded =
        new ApprovalBinding(
            approval.actorId(),
            approval.attributes().get("approvedModuleId"),
            approval.providerScope(),
            approval.attributes().get("accountRole"),
            approval.attributes().get("conversationId"),
            decoder.decode(approval.argumentsJson()),
            approval.providerGeneration());
    var invocation =
        new ApprovalBinding(
            context.actorId(),
            provider.descriptor().moduleId(),
            provider.descriptor().scope(),
            context.attributes().get("accountRole"),
            context.attributes().get("conversationId"),
            arguments,
            generation);
    return recorded.matches(invocation);
  }
}
