package org.zalava.web.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.options.AriaRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.modules.runtime.ManagedZalavaRuntime;
import org.zalava.modules.runtime.ZalavaRuntime;
import org.zalava.support.BrowserZalavaAcceptanceTest;
import org.zalava.support.ZalavaComponentTestInitializer;

@BrowserZalavaAcceptanceTest
@Import(ModuleLifecycleComponentTest.FixtureConfiguration.class)
class BrowserModuleLifecycleAcceptanceTest {
  private static final String LOGIN = "module-lifecycle-" + UUID.randomUUID();
  private static final String PASSWORD = "ModuleLifecyclePassword-123";

  @LocalServerPort int port;
  @Autowired AccountLifecycle accounts;
  @Autowired ZalavaRuntime runtime;

  @BeforeEach
  void prepare() throws IOException {
    resetFixture();
    accounts
        .findByLoginName(LOGIN)
        .orElseGet(() -> accounts.create(LOGIN, PASSWORD, AccountRole.ADMIN));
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
  void configureStartChangeAndStopWithoutRestartingSea() {
    try (Playwright playwright = Playwright.create();
        Browser browser =
            playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      signIn(page);
      page.navigate(baseUrl() + "/modules");
      var moduleLink = page.locator("[data-module=lifecycle-fixture] [data-module-detail-link]");
      PlaywrightAssertions.assertThat(moduleLink).hasText("Lifecycle fixture");
      assertThat(page.locator("[data-module=lifecycle-fixture]").innerText())
          .doesNotContain("Open module", "lifecycle-fixture");
      assertThat(page.locator("[data-module=lifecycle-fixture] p").allInnerTexts())
          .doesNotContain("Lifecycle fixture");
      for (String theme : new String[] {"light", "dark"}) {
        page.locator("html").evaluate("(root, theme) => root.dataset.theme = theme", theme);
        for (int width : new int[] {390, 768, 1440}) {
          page.setViewportSize(width, width == 390 ? 844 : width == 768 ? 1024 : 900);
          page.waitForFunction(
              "() => innerWidth>1024 || (()=>{const menu=document.querySelector('#zalava-product-navigation');return !menu || (getComputedStyle(menu).visibility==='hidden' && menu.getBoundingClientRect().right<=1);})()");
          Path screenshot =
              Path.of(
                  "build/browser-acceptance/a2ui-cutover/installed-module-"
                      + theme
                      + "-"
                      + width
                      + ".png");
          try {
            Files.createDirectories(screenshot.getParent());
          } catch (IOException exception) {
            throw new IllegalStateException(exception);
          }
          page.waitForFunction(
              "() => document.getAnimations().every(animation => animation.playState !== 'running')");
          page.screenshot(new Page.ScreenshotOptions().setPath(screenshot).setFullPage(true));
        }
      }
      page.locator("html").evaluate("root => root.dataset.theme = 'light'");
      moduleLink.focus();
      page.keyboard().press("Enter");
      assertThat(page.locator("[data-runtime-state]").getAttribute("data-runtime-state"))
          .isEqualTo("SETUP_REQUIRED");

      for (int width : new int[] {390, 768, 1440}) {
        page.setViewportSize(width, width == 390 ? 844 : width == 768 ? 1024 : 900);
        page.waitForFunction(
            "() => innerWidth>1024 || (()=>{const menu=document.querySelector('#zalava-product-navigation');return !menu || (getComputedStyle(menu).visibility==='hidden' && menu.getBoundingClientRect().right<=1);})()");
        page.getByRole(
                AriaRole.LINK, new Page.GetByRoleOptions().setName("Configure before starting"))
            .waitFor();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(Path.of("build/browser-acceptance/module-setup-" + width + ".png"))
                .setFullPage(true));
      }
      page.locator("input[name='configuration.fixture.endpoint']").fill("ready");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save configuration"))
          .click();
      page.getByText("Configuration saved and applied. Start the module when ready.").waitFor();
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Start module")).click();
      assertThat(page.locator("[data-runtime-state]").getAttribute("data-runtime-state"))
          .isEqualTo("RUNNING");

      page.getByText("No Chat tool providers are active for this module.").waitFor();
      page.getByText(
              "Modules can also provide background services used by other modules; those are separate from Chat tools. Optional tool providers need their own settings under Configuration.")
          .waitFor();
      page.locator("input[name='configuration.fixture.endpoint']").fill("broken");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save configuration"))
          .click();
      page.getByText(
              "Module configuration could not be activated. Previous settings remain active.")
          .waitFor();
      page.navigate(baseUrl() + "/modules/lifecycle-fixture");
      assertThat(page.locator("[data-runtime-state]").getAttribute("data-runtime-state"))
          .isEqualTo("RUNNING");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Stop module")).click();
      assertThat(page.locator("[data-runtime-state]").getAttribute("data-runtime-state"))
          .isEqualTo("STOPPED");
    }
  }

  private void signIn(Page page) {
    page.navigate(baseUrl() + "/login");
    page.locator("input[name=username]").fill(LOGIN);
    page.locator("input[name=password]").fill(PASSWORD);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
    page.locator("input[name=currentPassword]").fill(PASSWORD);
    page.locator("input[name=replacementPassword]").fill(PASSWORD + "-changed");
    page.locator("input[name=passwordConfirmation]").fill(PASSWORD + "-changed");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Change password")).click();
  }

  private String baseUrl() {
    return "http://127.0.0.1:" + port;
  }
}
