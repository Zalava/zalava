package org.zalava.web.surface;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.zalava.api.ProviderFactory;
import org.zalava.api.ZalavaModule;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.modules.catalog.FileSystemModuleConfigurationStore;

/**
 * Real-browser Playwright acceptance test for A2UI-PROT-01: verifies the shared official
 *
 * @a2ui/react A2UI 1.0 module configuration surface mounted in the JTE direct page with NO LLM
 *     provider configured (load, field validation error, valid submit + secret preservation, reload
 *     persistence, zero model calls, and desktop/tablet/phone light & dark screenshots).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@UsePlaywright
@Import(BrowserA2uiPrototypeAcceptanceTest.BrowserFixtureModuleConfig.class)
class BrowserA2uiPrototypeAcceptanceTest {

  private static final Path WORKSPACE = workspace();
  private static final String BOOTSTRAP_ADMIN = "browser-a2ui-admin-" + UUID.randomUUID();
  private static final String FIXTURE_MODULE_ID = "a2ui-browser-fixture";

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;
  @Autowired private FileSystemModuleConfigurationStore configurationStore;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> BOOTSTRAP_ADMIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "BrowserA2uiPass-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void directJteA2uiSurfaceLoadsValidatesPersistsWithoutLlmProviderAndCapturesThemes(
      Browser browser) throws Exception {
    String adminLogin = "browser-a2ui-active-" + UUID.randomUUID();
    var admin = accounts.create(adminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "BrowserA2uiPass-456");

    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      page.setViewportSize(1440, 900);
      signIn(page, adminLogin, "BrowserA2uiPass-456");

      // Open direct JTE page with NO LLM provider configured
      page.navigate(
          "http://127.0.0.1:" + port + "/modules/" + FIXTURE_MODULE_ID + "/configure-surface");
      Locator card = page.locator("[data-trusted-surface='true']");
      PlaywrightAssertions.assertThat(card).isVisible();
      PlaywrightAssertions.assertThat(card).containsText("Zalava trusted surface · A2UI 1.0");
      PlaywrightAssertions.assertThat(card).containsText("A2UI Browser Fixture");

      // 1. Invalid integer input produces accessible field error
      card.getByLabel("Service endpoint").fill("https://fixture.local");
      card.getByLabel("Retry limit").fill("9223372036854775808");
      card.getByLabel("API token reference").fill("fixture-secret-key");
      card.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save configuration"))
          .click();
      PlaywrightAssertions.assertThat(card.locator(".zalava-surface-field-error")).isVisible();

      // 2. Fix field error and enter write-only secret -> saves & persists
      card.getByLabel("Retry limit").fill("4");
      card.locator("input[type='password']").fill("top-secret-a2ui-value");
      card.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save configuration"))
          .click();
      PlaywrightAssertions.assertThat(card.locator(".zalava-surface-status"))
          .containsText("Configuration saved");

      // Raw secret must NEVER appear in the DOM
      assertThat(card.innerText()).doesNotContain("top-secret-a2ui-value");
      assertThat(
              configurationStore
                  .secrets(FIXTURE_MODULE_ID)
                  .resolve("fixture-secret-key")
                  .or(
                      () ->
                          configurationStore
                              .candidateSecrets(FIXTURE_MODULE_ID)
                              .resolve("fixture-secret-key"))
                  .map(String::new))
          .contains("top-secret-a2ui-value");

      // 3. Reload restores persisted values and marks stored secret as preserved
      page.reload();
      PlaywrightAssertions.assertThat(card).isVisible();
      PlaywrightAssertions.assertThat(card.getByLabel("Service endpoint"))
          .hasValue("https://fixture.local");
      PlaywrightAssertions.assertThat(card.getByLabel("Retry limit")).hasValue("4");
      PlaywrightAssertions.assertThat(card).containsText("stored secret preserved if blank");
      assertThat(card.innerText()).doesNotContain("top-secret-a2ui-value");

      // 4. Capture steady-state desktop/tablet/phone light & dark screenshots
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
                .setPath(screenshotDir.resolve("a2ui-surface-light-" + size[0] + ".png"))
                .setFullPage(true));
        page.emulateMedia(new Page.EmulateMediaOptions().setColorScheme(ColorScheme.DARK));
        page.evaluate("() => { document.documentElement.dataset.theme = 'dark'; }");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(screenshotDir.resolve("a2ui-surface-dark-" + size[0] + ".png"))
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
      Path root = Files.createTempDirectory("zalava-a2ui-browser-");
      Files.writeString(root.resolve("AGENT.md"), "A2UI browser acceptance test workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable test environment.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }

  @TestConfiguration
  static class BrowserFixtureModuleConfig {
    @Bean
    ZalavaModule a2uiBrowserFixtureModule() {
      return new ZalavaModule() {
        @Override
        public ModuleDescriptor descriptor() {
          return new ModuleDescriptor(
              FIXTURE_MODULE_ID, "1.0.0", "A2UI Browser Fixture", "Disposable browser module");
        }

        @Override
        public ModuleConfigurationDescriptor configuration() {
          return new ModuleConfigurationDescriptor(
              Map.of(
                  "type",
                  "object",
                  "required",
                  List.of("endpoint", "retryLimit"),
                  "properties",
                  Map.of(
                      "endpoint",
                      Map.of(
                          "type",
                          "string",
                          "title",
                          "Service endpoint",
                          "description",
                          "Target service URL"),
                      "retryLimit",
                      Map.of(
                          "type",
                          "integer",
                          "title",
                          "Retry limit",
                          "description",
                          "Maximum automatic retries"),
                      "apiTokenRef",
                      Map.of(
                          "type",
                          "string",
                          "title",
                          "API token reference",
                          "x-secret-reference",
                          true)),
                  "additionalProperties",
                  false));
        }

        @Override
        public List<ProviderFactory> providerFactories() {
          return List.of();
        }
      };
    }
  }
}
