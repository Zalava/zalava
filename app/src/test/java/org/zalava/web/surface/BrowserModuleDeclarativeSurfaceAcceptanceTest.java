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
import java.util.concurrent.atomic.AtomicInteger;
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
import org.zalava.api.InvocationContext;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ZalavaModule;
import org.zalava.api.extensions.surfaces.SurfaceAccessPolicy;
import org.zalava.api.extensions.surfaces.SurfaceActionDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceActionRequest;
import org.zalava.api.extensions.surfaces.SurfaceActionResult;
import org.zalava.api.extensions.surfaces.SurfaceApiVersion;
import org.zalava.api.extensions.surfaces.SurfaceDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceItem;
import org.zalava.api.extensions.surfaces.SurfaceSection;
import org.zalava.api.extensions.surfaces.SurfaceSnapshot;
import org.zalava.api.extensions.surfaces.ZalavaSurfaceExtension;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;

/**
 * Real-browser Playwright acceptance test for MGMT-CHAT-05: verifies a module-contributed
 * declarative surface renders at /modules/{moduleId}/surfaces/{surfaceId} with no LLM provider,
 * executes a declared action, persists state across reload, and captures light & dark themes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@UsePlaywright
@Import(BrowserModuleDeclarativeSurfaceAcceptanceTest.BrowserMgmt5FixtureConfig.class)
class BrowserModuleDeclarativeSurfaceAcceptanceTest {

  private static final Path WORKSPACE = workspace();
  private static final String BOOTSTRAP_ADMIN = "browser-mgmt5-boot-" + UUID.randomUUID();
  private static final String MODULE_ID = "browser-mgmt5-mod";
  private static final String SURFACE_ID = "status";

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> BOOTSTRAP_ADMIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "BrowserMgmt5Boot-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void moduleDeclarativeSurfaceRendersExecutesActionPersistsAndCapturesThemes(Browser browser)
      throws Exception {
    String adminLogin = "browser-mgmt5-admin-" + UUID.randomUUID();
    var admin = accounts.create(adminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "BrowserMgmt5Admin-456");

    String baseUrl = "http://127.0.0.1:" + port;
    Path shotsDir = Path.of("build", "browser-acceptance");
    Files.createDirectories(shotsDir);

    try (BrowserContext context =
        browser.newContext(
            new Browser.NewContextOptions()
                .setViewportSize(1440, 900)
                .setColorScheme(ColorScheme.LIGHT))) {
      Page page = context.newPage();
      page.navigate(baseUrl + "/login");
      page.locator("input[name='username']").fill(adminLogin);
      page.locator("input[name='password']").fill("BrowserMgmt5Admin-456");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
      page.waitForURL(url -> !url.contains("/login"));

      page.navigate(baseUrl + "/modules/" + MODULE_ID + "/surfaces/" + SURFACE_ID);
      Locator card =
          page.locator("[data-trusted-surface='true'][data-surface-kind='module-declarative']");
      PlaywrightAssertions.assertThat(card).isVisible();
      PlaywrightAssertions.assertThat(card).containsText("Checks run: 0");

      card.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Run check")).click();
      PlaywrightAssertions.assertThat(card).containsText("Checks run: 1");

      page.reload();
      PlaywrightAssertions.assertThat(
              page.locator("[data-trusted-surface='true'][data-surface-kind='module-declarative']"))
          .containsText("Checks run: 1");

      int[][] viewports = {{1440, 900}, {768, 1024}, {390, 844}};
      for (int[] vp : viewports) {
        page.setViewportSize(vp[0], vp[1]);
        for (String theme : new String[] {"light", "dark"}) {
          page.evaluate(
              "t => { document.documentElement.dataset.theme = t; localStorage.setItem('zalava-theme', t); }",
              theme);
          page.waitForTimeout(100);
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setPath(
                      shotsDir.resolve("mgmt5-module-surface-" + theme + "-" + vp[0] + ".png")));
        }
      }
    }
  }

  private static Path workspace() {
    try {
      Path root = Files.createTempDirectory("zalava-browser-mgmt5-");
      Files.writeString(root.resolve("AGENT.md"), "Browser MGMT-CHAT-05 workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable browser acceptance test.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }

  @TestConfiguration
  static class BrowserMgmt5FixtureConfig {
    @Bean
    ZalavaModule browserMgmt5FixtureModule() {
      AtomicInteger counter = new AtomicInteger(0);
      SurfaceDescriptor descriptor =
          new SurfaceDescriptor(
              SURFACE_ID,
              SurfaceApiVersion.V1,
              "Module status surface",
              "Opt-in declarative module surface",
              SurfaceAccessPolicy.ADMIN_ONLY,
              List.of(new SurfaceActionDescriptor("run-check", "Run check", false, false)));
      ZalavaSurfaceExtension extension =
          new ZalavaSurfaceExtension() {
            @Override
            public SurfaceDescriptor descriptor() {
              return descriptor;
            }

            @Override
            public SurfaceSnapshot render(InvocationContext context) {
              return buildSnapshot(counter.get(), "");
            }

            @Override
            public SurfaceActionResult handleAction(SurfaceActionRequest request) {
              int next = counter.incrementAndGet();
              return SurfaceActionResult.accepted(
                  "Completed check #" + next, buildSnapshot(next, "Completed check #" + next));
            }

            private SurfaceSnapshot buildSnapshot(int runs, String status) {
              return SurfaceSnapshot.builder(descriptor)
                  .summary("Checks run: " + runs)
                  .statusMessage(status)
                  .addSection(
                      SurfaceSection.itemList(
                          "Diagnostics",
                          List.of(
                              SurfaceItem.actionable(
                                  "health",
                                  "Service health",
                                  "Verifies module connectivity",
                                  "Runs: " + runs,
                                  "run-check",
                                  "Run check",
                                  Map.of("target", "health")))))
                  .build();
            }
          };

      return new ZalavaModule() {
        @Override
        public ModuleDescriptor descriptor() {
          return new ModuleDescriptor(MODULE_ID, "1.0.0", "Browser MGMT5 Module", "Fixture module");
        }

        @Override
        public List<ProviderFactory> providerFactories() {
          return List.of();
        }

        @Override
        public List<ZalavaSurfaceExtension> surfaceExtensions() {
          return List.of(extension);
        }
      };
    }
  }
}
