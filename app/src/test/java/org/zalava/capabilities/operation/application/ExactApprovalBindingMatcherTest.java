package org.zalava.capabilities.operation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.zalava.api.InvocationContext;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.capabilities.operation.adapter.out.json.JacksonToolArgumentDecoder;
import org.zalava.capabilities.operation.application.model.ToolApproval;
import org.zalava.capabilities.operation.application.port.out.ProviderCatalog;

class ExactApprovalBindingMatcherTest {
  @Test
  void matchesUnrelatedProviderBindingsOnlyWithCurrentHostIdentity() {
    var catalog = mock(ProviderCatalog.class);
    var matcher = new ExactApprovalBindingMatcher(catalog, new JacksonToolArgumentDecoder());
    var generation = UUID.randomUUID();
    var context =
        new InvocationContext(
            "actor", false, Map.of("accountRole", "MEMBER", "conversationId", "chat"));
    for (String module : List.of("fixture-alpha", "fixture-bravo")) {
      var provider = mock(ZalavaProvider.class);
      when(provider.descriptor())
          .thenReturn(
              new ProviderDescriptor(
                  "provider",
                  module,
                  "fixture",
                  "Fixture",
                  "Fixture",
                  "1",
                  ProviderCapabilities.toolsOnly(),
                  List.of(),
                  Map.of("instance", module)));
      when(catalog.generationOf(provider)).thenReturn(Optional.of(generation));
      var approval =
          new ToolApproval(
              "request",
              "provider",
              "write",
              "actor",
              Map.of("approvedModuleId", module, "accountRole", "MEMBER", "conversationId", "chat"),
              Map.of("instance", module),
              "{\"target\":\"one\"}",
              null,
              ToolApproval.Decision.ALLOWED,
              ToolApproval.ApprovalScope.TOOL,
              generation);
      assertThat(matcher.matches(approval, provider, context, Map.of("target", "one"))).isTrue();
      assertThat(matcher.matches(approval, provider, context, Map.of("target", "other"))).isFalse();
      var legacy =
          new ToolApproval(
              "legacy",
              "provider",
              "write",
              "actor",
              approval.attributes(),
              approval.providerScope(),
              approval.argumentsJson(),
              null,
              ToolApproval.Decision.ALLOWED,
              ToolApproval.ApprovalScope.TOOL);
      assertThat(matcher.matches(legacy, provider, context, Map.of("target", "one"))).isTrue();
      when(catalog.generationOf(provider)).thenReturn(Optional.of(UUID.randomUUID()));
      assertThat(matcher.matches(approval, provider, context, Map.of("target", "one"))).isFalse();
      when(catalog.generationOf(provider)).thenReturn(Optional.empty());
      assertThat(matcher.matches(approval, provider, context, Map.of("target", "one"))).isFalse();
    }
  }
}
