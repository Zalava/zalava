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
import org.zalava.api.extensions.surfaces.SurfaceActionField;
import org.zalava.api.extensions.surfaces.SurfaceActionRequest;
import org.zalava.api.extensions.surfaces.SurfaceActionResult;
import org.zalava.api.extensions.surfaces.SurfaceApiVersion;
import org.zalava.api.extensions.surfaces.SurfaceDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceItem;
import org.zalava.api.extensions.surfaces.SurfaceSection;
import org.zalava.api.extensions.surfaces.SurfaceSnapshot;
import org.zalava.api.extensions.surfaces.ZalavaSurfaceExtension;
import org.zalava.api.extensions.web.WebExtensionDescriptor;
import org.zalava.api.extensions.web.WebExtensionRegistry;
import org.zalava.api.extensions.web.ZalavaWebExtension;
import org.zalava.api.extensions.web.ZalavaWebResponse;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccessDecision;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.modules.web.application.port.in.ModulePageAccess;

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
  @Autowired private ModulePageAccess pageAccess;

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
    String memberLogin = "browser-mgmt5-member-" + UUID.randomUUID();
    var member = accounts.create(memberLogin, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(member.id(), "TempPass-123", "BrowserMgmt5Member-456");
    pageAccess.setOverride(
        admin.id().toString(), member.id().toString(), MODULE_ID, SURFACE_ID, AccessDecision.ALLOW);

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
      page.locator("input[name='username']").fill(memberLogin);
      page.locator("input[name='password']").fill("BrowserMgmt5Member-456");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
      page.waitForURL(url -> !url.contains("/login"));

      page.navigate(baseUrl + "/apps/" + MODULE_ID + "/" + SURFACE_ID);
      Locator card =
          page.locator("[data-trusted-surface='true'][data-surface-kind='module-declarative']");
      PlaywrightAssertions.assertThat(card).isVisible();
      PlaywrightAssertions.assertThat(card).containsText("Checks run: 0");

      Locator healthForm =
          card.getByRole(
              AriaRole.FORM,
              new Locator.GetByRoleOptions().setName("Run check · Diagnostics · Service health"));
      Locator otherForm =
          card.getByRole(
              AriaRole.FORM,
              new Locator.GetByRoleOptions().setName("Run check · Diagnostics · Cache health"));
      Locator target = healthForm.getByLabel("Check target");
      Locator otherTarget = otherForm.getByLabel("Check target");
      otherTarget.fill("cache draft");
      target.fill("invalid");
      Locator run =
          healthForm.getByRole(
              AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Run check"));
      run.click();
      PlaywrightAssertions.assertThat(card).containsText("Enter health.");
      PlaywrightAssertions.assertThat(target).hasValue("invalid");
      target.fill("health");
      target.press("Enter");
      PlaywrightAssertions.assertThat(card).containsText("Checks run: 1");
      PlaywrightAssertions.assertThat(otherTarget).hasValue("cache draft");

      page.reload();
      PlaywrightAssertions.assertThat(
              page.locator("[data-trusted-surface='true'][data-surface-kind='module-declarative']"))
          .containsText("Checks run: 1");

      captureViewports(page, shotsDir, "apps");

      page.navigate(baseUrl + "/chat");
      page.getByText("Apps in Chat").click();
      page.getByLabel("App", new Page.GetByLabelOptions().setExact(true))
          .selectOption(MODULE_ID + "/" + SURFACE_ID);
      PlaywrightAssertions.assertThat(card).containsText("Checks run: 1");
      captureViewports(page, shotsDir, "chat");
      page.setViewportSize(1440, 900);
      otherForm.getByRole(AriaRole.BUTTON).focus();
      page.keyboard().press("Tab");
      PlaywrightAssertions.assertThat(
              card.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Refresh")))
          .isFocused();
      page.keyboard().press("Tab");
      PlaywrightAssertions.assertThat(
              card.getByRole(AriaRole.LINK, new Locator.GetByRoleOptions().setName("Open in Apps")))
          .isFocused();
      target.fill("health");
      run.click();
      PlaywrightAssertions.assertThat(card).containsText("Checks run: 2");

      pageAccess.setOverride(
          admin.id().toString(),
          member.id().toString(),
          MODULE_ID,
          SURFACE_ID,
          AccessDecision.DENY);
      target.fill("health");
      run.click();
      PlaywrightAssertions.assertThat(card)
          .containsText("Access to this module surface is denied.");
      page.waitForResponse(
          response -> response.url().endsWith("/api/surfaces/module-catalog"), page::reload);
      PlaywrightAssertions.assertThat(page.getByText("Apps in Chat")).hasCount(0);
    }
  }

  private static void captureViewports(Page page, Path shotsDir, String entryPoint) {
    int[][] viewports = {{1440, 900}, {768, 1024}, {390, 844}};
    for (int[] viewport : viewports) {
      page.setViewportSize(viewport[0], viewport[1]);
      for (String theme : List.of("light", "dark")) {
        page.evaluate(
            """
            async theme => {
              document.documentElement.dataset.theme = theme;
              await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
              await Promise.all(document.getAnimations().filter(animation =>
                Number.isFinite(animation.effect?.getComputedTiming().endTime)
              ).map(animation => animation.finished.catch(() => {})));
            }
            """,
            theme);
        page.screenshot(
            new Page.ScreenshotOptions()
                .setFullPage(true)
                .setPath(
                    shotsDir.resolve(
                        "module-surface-"
                            + entryPoint
                            + "-"
                            + theme
                            + "-"
                            + viewport[0]
                            + ".png")));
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
              SurfaceAccessPolicy.AUTHENTICATED_ACTOR,
              List.of(
                  new SurfaceActionDescriptor(
                      "run-check",
                      "Run check",
                      false,
                      false,
                      List.of(new SurfaceActionField("target", "Check target", "text", true)))));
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
              if (!SURFACE_ID.equals(request.context().attributes().get("authorizedPageId"))) {
                return SurfaceActionResult.rejected("Apps page access required.");
              }
              if (!"health".equals(request.values().get("target"))) {
                return SurfaceActionResult.validationFailed(
                    "Check target is invalid.", Map.of("target", "Enter health."));
              }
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
                                  Map.of()),
                              SurfaceItem.actionable(
                                  "cache",
                                  "Cache health",
                                  "Verifies fixture cache connectivity",
                                  "",
                                  "run-check",
                                  "Run check",
                                  Map.of()))))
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

        @Override
        public List<ZalavaWebExtension> webExtensions() {
          return List.of(
              new ZalavaWebExtension() {
                @Override
                public WebExtensionDescriptor descriptor() {
                  return new WebExtensionDescriptor(
                      MODULE_ID, SURFACE_ID, "Module status", "Check module status");
                }

                @Override
                public void register(WebExtensionRegistry registry) {
                  registry
                      .page(SURFACE_ID)
                      .get("/", request -> ZalavaWebResponse.html("Classic status page"));
                }
              });
        }
      };
    }
  }
}
