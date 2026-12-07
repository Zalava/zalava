package org.zalava.web.surface;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.junit.UsePlaywright;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.ColorScheme;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ProviderFactoryContext;
import org.zalava.api.ProviderFactoryDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;

/**
 * Real-browser Playwright acceptance test for MGMT-CHAT-04: verifies /modules/surface and
 * /zalava/accounts/permissions/surface without an LLM provider, updates member tool default access
 * and persists across reload, and captures desktop/tablet/phone light & dark screenshots.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@UsePlaywright
@Import(BrowserManagementSurfacesAcceptanceTest.BrowserMgmt4FixtureConfig.class)
class BrowserManagementSurfacesAcceptanceTest {

  private static final Path WORKSPACE = workspace();
  private static final String BOOTSTRAP_ADMIN = "browser-mgmt4-boot-" + UUID.randomUUID();
  private static final String FIXTURE_MODULE_ID = "browser-mgmt4-mod";
  private static final String FIXTURE_PROVIDER_ID = "browser-mgmt4-provider";

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> BOOTSTRAP_ADMIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "BrowserMgmt4Boot-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void directModuleListAndPermissionsSurfacesRenderTogglePersistAndCaptureThemes(Browser browser)
      throws Exception {
    String adminLogin = "browser-mgmt4-admin-" + UUID.randomUUID();
    var admin = accounts.create(adminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "BrowserMgmt4Pass-456");

    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      page.setViewportSize(1440, 900);
      signIn(page, adminLogin, "BrowserMgmt4Pass-456");

      // 1. Direct module list surface works with NO LLM provider
      page.navigate("http://127.0.0.1:" + port + "/modules/surface");
      Locator listCard =
          page.locator("[data-trusted-surface='true'][data-surface-kind='module-list']");
      PlaywrightAssertions.assertThat(listCard).isVisible();
      PlaywrightAssertions.assertThat(listCard).containsText("Browser MGMT4 Fixture");

      // 2. Direct role/permission surface loads and toggles member tool access
      page.navigate(
          "http://127.0.0.1:"
              + port
              + "/zalava/accounts/permissions/surface?moduleId="
              + FIXTURE_MODULE_ID);
      Locator permCard =
          page.locator("[data-trusted-surface='true'][data-surface-kind='role-permissions']");
      PlaywrightAssertions.assertThat(permCard).isVisible();
      Locator toolRow =
          permCard.locator(
              "[data-permission-tool-row='"
                  + FIXTURE_MODULE_ID
                  + ":"
                  + FIXTURE_PROVIDER_ID
                  + ":inspect_fixture']");
      PlaywrightAssertions.assertThat(toolRow).containsText("Admins only");
      toolRow
          .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Allow members"))
          .click();
      PlaywrightAssertions.assertThat(toolRow).containsText("Members allowed");

      // Reload persists the updated permission
      page.reload();
      PlaywrightAssertions.assertThat(toolRow).containsText("Members allowed");

      // Capture steady-state desktop/tablet/phone light & dark screenshots
      Path screenshotDir = Files.createDirectories(Path.of("build/browser-acceptance"));
      page.evaluate(
          """
          () => {
            const style = document.createElement('style');
            style.id = 'zalava-test-no-transitions';
            style.textContent = '*,*::before,*::after{transition:none!important;animation:none!important;}';
            document.head.appendChild(style);
          }
          """);
      for (int[] size : new int[][] {{1440, 900}, {768, 1024}, {390, 844}}) {
        page.setViewportSize(size[0], size[1]);
        settleNavigation(page);
        page.emulateMedia(new Page.EmulateMediaOptions().setColorScheme(ColorScheme.LIGHT));
        page.evaluate("() => { document.documentElement.dataset.theme = 'light'; }");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(screenshotDir.resolve("mgmt4-permissions-light-" + size[0] + ".png"))
                .setFullPage(true));
        page.emulateMedia(new Page.EmulateMediaOptions().setColorScheme(ColorScheme.DARK));
        page.evaluate("() => { document.documentElement.dataset.theme = 'dark'; }");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(screenshotDir.resolve("mgmt4-permissions-dark-" + size[0] + ".png"))
                .setFullPage(true));
      }
    }
  }

  private void signIn(Page page, String login, String password) {
    page.navigate("http://127.0.0.1:" + port + "/login");
    page.locator("input[name=username]").fill(login);
    page.locator("input[name=password]").fill(password);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
    page.waitForURL("**/chat");
  }

  private static void settleNavigation(Page page) {
    page.waitForFunction(
        """
        () => {
          const menu = document.querySelector('.navbar-menu');
          if (!menu || window.innerWidth > 1024) return true;
          const bounds = menu.getBoundingClientRect();
          return menu.classList.contains('is-active') ? Math.abs(bounds.left) < .5 : bounds.right <= .5;
        }
        """);
  }

  private static Path workspace() {
    try {
      Path root = Files.createTempDirectory("zalava-mgmt4-browser-");
      Files.writeString(root.resolve("AGENT.md"), "MGMT-CHAT-04 browser test workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable test environment.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }

  @TestConfiguration
  static class BrowserMgmt4FixtureConfig {
    @Bean
    ZalavaModule browserMgmt4FixtureModule() {
      return new ZalavaModule() {
        @Override
        public ModuleDescriptor descriptor() {
          return new ModuleDescriptor(
              FIXTURE_MODULE_ID, "1.0.0", "Browser MGMT4 Fixture", "Disposable browser fixture");
        }

        @Override
        public ModuleConfigurationDescriptor configuration() {
          return new ModuleConfigurationDescriptor(
              Map.of("type", "object", "properties", Map.of()));
        }

        @Override
        public List<ProviderFactory> providerFactories() {
          return List.of(
              new ProviderFactory() {
                @Override
                public ProviderFactoryDescriptor descriptor() {
                  return new ProviderFactoryDescriptor(
                      FIXTURE_PROVIDER_ID,
                      FIXTURE_MODULE_ID,
                      "test",
                      "Browser MGMT4 Provider",
                      "Fixture provider");
                }

                @Override
                public List<ZalavaProvider> createProviders(ProviderFactoryContext context) {
                  return List.of(
                      new ZalavaProvider() {
                        @Override
                        public ProviderDescriptor descriptor() {
                          return new ProviderDescriptor(
                              FIXTURE_PROVIDER_ID,
                              FIXTURE_MODULE_ID,
                              "test",
                              "Browser MGMT4 Provider",
                              "Fixture provider",
                              "1.0.0",
                              null,
                              List.of("zalava_backed"),
                              Map.of("workspace", "fixture"));
                        }

                        @Override
                        public ProviderCapabilities capabilities() {
                          return ProviderCapabilities.toolsOnly();
                        }

                        @Override
                        public List<ZalavaToolDescriptor> listTools() {
                          return List.of(
                              new ZalavaToolDescriptor(
                                  "inspect_fixture", "Inspect fixture data", false));
                        }
                      });
                }
              });
        }
      };
    }
  }
}
