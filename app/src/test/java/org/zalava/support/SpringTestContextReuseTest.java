package org.zalava.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Enforces Spring TestContext reuse conventions so new integration, component, and browser
 * acceptance tests reuse shared contexts instead of adding unnecessary isolated contexts.
 */
class SpringTestContextReuseTest {

  private static final Path TEST_ROOT = Path.of("src/test/java/org/zalava");
  private static final Pattern RAW_SPRING_BOOT_TEST = Pattern.compile("@SpringBootTest\\b");
  private static final Pattern DYNAMIC_PROPERTY_SOURCE =
      Pattern.compile("@DynamicPropertySource\\b");
  private static final Pattern DETERMINISTIC_MODEL_TEST_BEAN =
      Pattern.compile("@TestBean\\s*\\([^)]*\"deterministicChatModel\"");

  private static final Set<String> RAW_SPRING_BOOT_TEST_ALLOWLIST =
      Set.of(
          "org.zalava.assistant.agent.api.AgentRunRecordControllerComponentTest",
          "org.zalava.assistant.chat.api.BrowserFileAcceptanceTest",
          "org.zalava.assistant.chat.api.BrowserOnboardingAcceptanceTest",
          "org.zalava.assistant.chat.ws.UiChatWebSocketApprovalComponentTest",
          "org.zalava.assistant.models.configuration.LiveProviderComponentTest",
          "org.zalava.capabilities.discovery.adapter.in.http.CapabilityGapAdminComponentTest",
          "org.zalava.capabilities.management.BrowserManagementChatAcceptanceTest",
          "org.zalava.identity.accounts.ManagementMetricsEndpointComponentTest",
          "org.zalava.knowledge.acceptance.OcrWorkerAcceptanceTest",
          "org.zalava.modules.catalog.install.acceptance.IndexedInstallAcceptanceTest",
          "org.zalava.modules.catalog.install.acceptance.IndexedInstallPermissionNegativeTest",
          "org.zalava.modules.catalog.install.acceptance.IndexedInstallPrivatePackagesAuthNegativeTest",
          "org.zalava.modules.catalog.install.acceptance.ModuleCompatibilityAcceptanceTest",
          "org.zalava.modules.managedservices.adapter.in.http.ManagedServiceInstallationComponentTest",
          "org.zalava.modules.managedservices.adapter.in.http.ManagedServiceUpgradeComponentTest",
          "org.zalava.modules.web.ZalavaWebExtensionControllerComponentTest",
          "org.zalava.platform.persistence.PostgreSqlSchemaParityIntegrationTest",
          "org.zalava.web.control.adapter.in.http.DevelopmentAdminRestApiComponentTest",
          "org.zalava.web.surface.BrowserA2uiPrototypeAcceptanceTest",
          "org.zalava.web.surface.BrowserManagementSurfacesAcceptanceTest",
          "org.zalava.web.surface.BrowserModuleDeclarativeSurfaceAcceptanceTest",
          "org.zalava.web.surface.ManagementSurfaceControllerTest",
          "org.zalava.web.surface.ModuleDeclarativeSurfaceControllerTest",
          "org.zalava.web.surface.TrustedSurfaceControllerTest",
          "org.zalava.web.ui.ActuatorRestartComponentTest",
          "org.zalava.web.ui.BrowserJobsAcceptanceTest",
          "org.zalava.web.ui.BrowserManagedServiceRecoveryAcceptanceTest",
          "org.zalava.web.ui.BrowserModuleConfigurationAcceptanceTest",
          "org.zalava.web.ui.BrowserModuleManagementAcceptanceTest",
          "org.zalava.web.ui.JobDetailControllerComponentTest",
          "org.zalava.web.ui.JobEvidenceControllerComponentTest",
          "org.zalava.web.ui.ManagedObservabilityControlUiComponentTest",
          "org.zalava.web.ui.ManagementRestartSecurityComponentTest",
          "org.zalava.web.ui.ModuleMarketplaceComponentTest",
          "org.zalava.web.ui.ModulesControllerComponentTest",
          "org.zalava.web.ui.ZalavaControlWorkspaceComponentTest");

  private static final Set<String> DYNAMIC_PROPERTY_SOURCE_ALLOWLIST =
      Set.of(
          "org.zalava.assistant.agent.api.AgentRunRecordControllerComponentTest",
          "org.zalava.assistant.chat.api.BrowserFileAcceptanceTest",
          "org.zalava.assistant.chat.api.BrowserOnboardingAcceptanceTest",
          "org.zalava.assistant.chat.ws.UiChatWebSocketApprovalComponentTest",
          "org.zalava.assistant.models.configuration.LiveProviderComponentTest",
          "org.zalava.capabilities.discovery.adapter.in.http.CapabilityGapAdminComponentTest",
          "org.zalava.capabilities.management.BrowserManagementChatAcceptanceTest",
          "org.zalava.identity.accounts.ManagementMetricsEndpointComponentTest",
          "org.zalava.knowledge.acceptance.OcrWorkerAcceptanceTest",
          "org.zalava.modules.catalog.install.acceptance.IndexedInstallAcceptanceTest",
          "org.zalava.modules.catalog.install.acceptance.IndexedInstallPermissionNegativeTest",
          "org.zalava.modules.catalog.install.acceptance.IndexedInstallPrivatePackagesAuthNegativeTest",
          "org.zalava.modules.catalog.install.acceptance.ModuleCompatibilityAcceptanceTest",
          "org.zalava.modules.managedservices.adapter.in.http.ManagedServiceInstallationComponentTest",
          "org.zalava.modules.managedservices.adapter.in.http.ManagedServiceUpgradeComponentTest",
          "org.zalava.modules.web.ZalavaWebExtensionControllerComponentTest",
          "org.zalava.platform.persistence.PostgreSqlSchemaParityIntegrationTest",
          "org.zalava.web.control.adapter.in.http.DevelopmentAdminRestApiComponentTest",
          "org.zalava.web.surface.BrowserA2uiPrototypeAcceptanceTest",
          "org.zalava.web.surface.BrowserManagementSurfacesAcceptanceTest",
          "org.zalava.web.surface.BrowserModuleDeclarativeSurfaceAcceptanceTest",
          "org.zalava.web.surface.ManagementSurfaceControllerTest",
          "org.zalava.web.surface.ModuleDeclarativeSurfaceControllerTest",
          "org.zalava.web.surface.TrustedSurfaceControllerTest",
          "org.zalava.web.ui.ActuatorRestartComponentTest",
          "org.zalava.web.ui.BrowserJobsAcceptanceTest",
          "org.zalava.web.ui.BrowserManagedServiceRecoveryAcceptanceTest",
          "org.zalava.web.ui.BrowserModuleConfigurationAcceptanceTest",
          "org.zalava.web.ui.BrowserModuleManagementAcceptanceTest",
          "org.zalava.web.ui.JobDetailControllerComponentTest",
          "org.zalava.web.ui.JobEvidenceControllerComponentTest",
          "org.zalava.web.ui.ManagementRestartSecurityComponentTest",
          "org.zalava.web.ui.ModuleLifecycleComponentTest",
          "org.zalava.web.ui.ModuleMarketplaceComponentTest",
          "org.zalava.web.ui.ModulesControllerComponentTest",
          "org.zalava.web.ui.ZalavaControlWorkspaceComponentTest");

  @Test
  void testsReuseSharedContextsAndAvoidCacheBustingOverrides() throws IOException {
    Set<String> cacheBusters = new TreeSet<>();
    Set<String> deterministicTestBeans = new TreeSet<>();
    Set<String> rawSpringBootTests = new TreeSet<>();
    Set<String> dynamicPropertySources = new TreeSet<>();

    try (var paths = Files.walk(TEST_ROOT)) {
      for (Path file : paths.filter(path -> path.toString().endsWith(".java")).toList()) {
        String relative = TEST_ROOT.relativize(file).toString().replace('\\', '/');
        if (relative.startsWith("support/") || relative.startsWith("architecture/fixture/")) {
          continue;
        }
        String className = "org.zalava." + relative.replace('/', '.').replaceAll("\\.java$", "");
        String content = Files.readString(file);
        if (content.contains("zalava.test.context=")) {
          cacheBusters.add(className);
        }
        if (DETERMINISTIC_MODEL_TEST_BEAN.matcher(content).find()) {
          deterministicTestBeans.add(className);
        }
        if (RAW_SPRING_BOOT_TEST.matcher(content).find()) {
          rawSpringBootTests.add(className);
        }
        if (DYNAMIC_PROPERTY_SOURCE.matcher(content).find()) {
          dynamicPropertySources.add(className);
        }
      }
    }

    assertThat(cacheBusters)
        .as(
            "Do not use dummy zalava.test.context cache-busters; scope test data with unique IDs instead")
        .isEmpty();
    assertThat(deterministicTestBeans)
        .as(
            "Autowire DelegatingTestChatModel and call use(...) in @BeforeEach instead of @TestBean(name = \"deterministicChatModel\")")
        .isEmpty();
    assertThat(rawSpringBootTests)
        .as(
            "Reuse @ZalavaComponentTest, @SecureZalavaComponentTest, @AuthenticatedZalavaComponentTest, @MutableWorkspaceComponentTest, @SecureMutableWorkspaceComponentTest, or @BrowserZalavaAcceptanceTest instead of adding raw @SpringBootTest classes")
        .isSubsetOf(RAW_SPRING_BOOT_TEST_ALLOWLIST);
    assertThat(dynamicPropertySources)
        .as(
            "Reuse ZalavaComponentTestInitializer properties instead of adding per-class @DynamicPropertySource")
        .isSubsetOf(DYNAMIC_PROPERTY_SOURCE_ALLOWLIST);
  }
}
