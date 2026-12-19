package org.zalava.capabilities.discovery.adapter.out.springai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.capabilities.discovery.application.port.in.RegisteredToolCallbacks.ProviderGuidance;
import org.zalava.capabilities.operation.adapter.in.agent.ZalavaProviderToolInvoker;
import org.zalava.capabilities.operation.application.port.out.ProviderCatalog;

class ZalavaToolCallbackCatalogTest {

  @Test
  void returnsSortedSanitizedBoundedGuidanceOnlyForProvidersWithAllowedTools() {
    ZalavaToolDescriptor allowedTool = new ZalavaToolDescriptor("list", "List items", false);
    ZalavaToolDescriptor deniedTool = new ZalavaToolDescriptor("delete", "Delete item", true);
    ZalavaProvider zeta =
        provider(
            "zeta",
            "Zeta Tools",
            ProviderCapabilities.toolsOnly(),
            List.of(allowedTool),
            Optional.of("  Line one\n\tline\u0007   two.  "));
    ZalavaProvider alpha =
        provider(
            "alpha",
            "Alpha Tools",
            ProviderCapabilities.toolsOnly(),
            List.of(allowedTool),
            Optional.of("a".repeat(ZalavaProvider.MAX_USAGE_GUIDANCE_CHARS + 50)));
    ZalavaProvider denied =
        provider(
            "denied",
            "Denied Tools",
            ProviderCapabilities.toolsOnly(),
            List.of(deniedTool),
            Optional.of("Should never appear"));
    ZalavaProvider blank =
        provider(
            "blank",
            "Blank Tools",
            ProviderCapabilities.toolsOnly(),
            List.of(allowedTool),
            Optional.of("   \n\t  "));
    ZalavaProvider nullOptional =
        provider(
            "null-opt",
            "Null Optional Tools",
            ProviderCapabilities.toolsOnly(),
            List.of(allowedTool),
            null);
    ZalavaProvider noToolsCap =
        provider(
            "no-tools",
            "No Tools",
            new ProviderCapabilities(false, false, false, false, false, false, false, false),
            List.of(allowedTool),
            Optional.of("No tool capability"));

    ProviderCatalog providerCatalog = mock(ProviderCatalog.class);
    when(providerCatalog.providers())
        .thenReturn(List.of(zeta, alpha, denied, blank, nullOptional, noToolsCap));
    ZalavaToolCallbackCatalog catalog =
        new ZalavaToolCallbackCatalog(
            providerCatalog,
            mock(ZalavaProviderToolInvoker.class),
            (provider, tool) -> tool.name().equals("list"));

    List<ProviderGuidance> guidance = catalog.providerGuidance();

    assertThat(guidance)
        .containsExactly(
            new ProviderGuidance(
                "alpha", "Alpha Tools", "a".repeat(ZalavaProvider.MAX_USAGE_GUIDANCE_CHARS)),
            new ProviderGuidance("zeta", "Zeta Tools", "Line one line two."));
  }

  private static ZalavaProvider provider(
      String id,
      String displayName,
      ProviderCapabilities capabilities,
      List<ZalavaToolDescriptor> tools,
      Optional<String> usageGuidance) {
    ZalavaProvider provider = mock(ZalavaProvider.class);
    when(provider.descriptor())
        .thenReturn(
            new ProviderDescriptor(
                id,
                "module-" + id,
                "test",
                displayName,
                "Description",
                "1",
                capabilities,
                List.of(),
                Map.of()));
    when(provider.capabilities()).thenReturn(capabilities);
    when(provider.listTools()).thenReturn(tools);
    when(provider.usageGuidance()).thenReturn(usageGuidance);
    return provider;
  }
}
