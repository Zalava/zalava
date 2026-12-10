package org.zalava.web.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.AriaRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.modules.catalog.FileSystemModuleConfigurationStore;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.runtime.ManagedZalavaRuntime;
import org.zalava.modules.runtime.ZalavaRuntime;
import org.zalava.support.BrowserZalavaAcceptanceTest;
import org.zalava.support.ZalavaComponentTestInitializer;

@BrowserZalavaAcceptanceTest
@Import(ModuleLifecycleComponentTest.FixtureConfiguration.class)
class BrowserModuleUpgradeAcceptanceTest {
  private static final String LOGIN = "upgrade-browser-" + UUID.randomUUID();
  @LocalServerPort int port;
  @Autowired AccountLifecycle accounts;
  @Autowired FileSystemModuleConfigurationStore configurations;
  @Autowired ZalavaRuntime runtime;

  @BeforeEach
  void prepare() throws IOException {
    resetFixture();
    accounts
        .findByLoginName(LOGIN)
        .orElseGet(() -> accounts.create(LOGIN, "UpgradeBrowserPassword-123", AccountRole.ADMIN));
  }

  @AfterEach
  void cleanup() throws IOException {
    resetFixture();
  }

  private void resetFixture() throws IOException {
    ((ManagedZalavaRuntime) runtime).stop("lifecycle-fixture");
    Path configDir =
        ZalavaComponentTestInitializer.moduleConfigurationRootPath()
            .resolve("module-configuration")
            .resolve("lifecycle-fixture");
    if (Files.exists(configDir)) {
      try (var paths = Files.walk(configDir)) {
        paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
      }
    }
  }

  @Test
  void administratorCanCorrectIncompatibleSavedSettings() throws Exception {
    configurations.saveCandidate(
        new ModuleConfigurationSnapshot(
            "lifecycle-fixture",
            "0.9.0",
            "old",
            Map.of("fixture", Map.of("endpoint", 123)),
            Map.of()),
        Map.of());
    configurations.promoteCandidate("lifecycle-fixture");
    assertThatThrownBy(() -> ((ManagedZalavaRuntime) runtime).start("lifecycle-fixture"))
        .isInstanceOf(IllegalArgumentException.class);
    try (Playwright playwright = Playwright.create();
        Browser browser =
            playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      String base = "http://127.0.0.1:" + port;
      page.navigate(base + "/login");
      page.locator("input[name=username]").fill(LOGIN);
      page.locator("input[name=password]").fill("UpgradeBrowserPassword-123");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
      page.locator("input[name=currentPassword]").fill("UpgradeBrowserPassword-123");
      page.locator("input[name=replacementPassword]").fill("UpgradeBrowserPassword-456");
      page.locator("input[name=passwordConfirmation]").fill("UpgradeBrowserPassword-456");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Change password"))
          .click();
      page.navigate(base + "/modules/lifecycle-fixture");
      assertThat(
              page.getByText(
                      "Review the saved settings for this module version.",
                      new Page.GetByTextOptions().setExact(false))
                  .isVisible())
          .isTrue();
      page.locator("input[name='configuration.fixture.endpoint']").fill("ready");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save configuration"))
          .click();
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Start module")).click();
      assertThat(page.locator("[data-runtime-state]").getAttribute("data-runtime-state"))
          .isEqualTo("RUNNING");
    }
  }
}
