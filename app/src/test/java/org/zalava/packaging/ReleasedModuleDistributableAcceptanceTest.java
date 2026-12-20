package org.zalava.packaging;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.RequestOptions;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.jobrunr.jobs.context.JobContext;
import org.jobrunr.jobs.mappers.JobMapper;
import org.jobrunr.scheduling.JobScheduler;
import org.jobrunr.storage.sql.postgres.PostgresStorageProvider;
import org.jobrunr.utils.mapper.JsonMapperFactory;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.capabilities.approval.adapter.out.filesystem.FileSystemApprovalRequestStore;
import org.zalava.capabilities.discovery.adapter.out.springai.ZalavaToolCallbackNames;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.support.AcceptanceTiming;
import org.zalava.support.DigitalPdfFixture;
import org.zalava.support.PostgreSqlTestDatabase;
import org.zalava.tasks.adapter.in.jobrunr.TaskHandler;
import org.zalava.tasks.adapter.out.filesystem.ActorFileSystemTaskStore;
import org.zalava.tasks.domain.ActorTaskExecutionReference;
import org.zalava.tasks.domain.ActorTaskReference;
import org.zalava.tasks.domain.Task;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Real released JARs, a packaged host process, real PostgreSQL and browser entry points. */
@Tag("released-module-distributable")
class ReleasedModuleDistributableAcceptanceTest {
  private static final Pattern STARTED_HTTP_PORT =
      Pattern.compile("Tomcat started on port (\\d+) \\(http\\) with context path");
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String LOGIN = "released-module-admin";
  private static final String INITIAL_PASSWORD = "DisposableSdkPassword-123";
  private static final String PASSWORD = INITIAL_PASSWORD + "-changed";
  private final Path diagnostics =
      Path.of("build/reports/released-module-acceptance", UUID.randomUUID().toString())
          .toAbsolutePath();
  private final HttpClient http =
      HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
  private Process process;
  String ociImage;
  boolean ociCompose;
  private OciComposeFleet ociComposeFleet;
  private String ociContainer;
  private CatalogReleaseProxy catalogProxy;
  private String baseUrl;
  private int generation;

  @Test
  @Tag("local-linux-voice-module")
  @Timeout(value = 5, unit = TimeUnit.MINUTES)
  void localLinuxModuleSetupInPackagedHost() throws Exception {
    String artifact = System.getenv("ZALAVA_TEST_LINUX_MODULE");
    Assumptions.assumeTrue(artifact != null && !artifact.isBlank());
    Files.createDirectories(diagnostics);
    Path workspace = Files.createDirectories(diagnostics.resolve("workspace"));
    Files.writeString(workspace.resolve("AGENT.md"), "Disposable Linux voice setup test");
    Files.writeString(
        workspace.resolve("application.properties"), "server.forward-headers-strategy=framework\n");
    try (PostgreSQLContainer postgres =
            PostgreSqlTestDatabase.newContainer()
                .withDatabaseName("voice_setup")
                .withUsername("voice_setup")
                .withPassword(UUID.randomUUID().toString());
        Playwright playwright = Playwright.create();
        Browser browser =
            playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        BrowserContext context =
            browser.newContext(
                new Browser.NewContextOptions()
                    .setExtraHTTPHeaders(Map.of("X-Forwarded-Proto", "https")))) {
      postgres.start();
      Page page = context.newPage();
      start(postgres, workspace, "dev");
      signIn(page, LOGIN, INITIAL_PASSWORD, true);
      page.navigate(baseUrl + "/modules");
      if (page.locator("[data-module-developer-options]").getAttribute("open") == null)
        page.locator("[data-module-developer-options] summary").click();
      page.locator("input[name=moduleJar]").setInputFiles(Path.of(artifact));
      page.locator("[data-action=upload-module]").click();
      page.getByText("Uploaded zalava-module-voice-client-linux 0.1.0-alpha.1 installed").waitFor();
      stop();
      start(postgres, workspace, "dev");
      context.clearCookies();
      signIn(page, LOGIN, PASSWORD, false);
      startModule(page, "zalava-module-voice-client-linux");
      page.navigate(baseUrl + "/apps/zalava-module-voice-client-linux/voice-setup");
      page.locator("#voice-status")
          .getByText(
              "No room commands are configured.", new Locator.GetByTextOptions().setExact(false))
          .waitFor();
      page.locator("#voice-origin").fill("https://voice.example");
      page.locator("#voice-room").fill("lounge");
      for (int width : List.of(1440, 768, 390)) {
        page.setViewportSize(width, 900);
        if (width <= 1024)
          page.waitForFunction(
              "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden'");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("linux-setup-" + width + ".png")));
      }
      page.locator("#voice-pair button").click();
      page.locator("#voice-result").waitFor();
      assertThat(page.locator("#voice-token").inputValue()).hasSize(43);
      assertThat(page.locator("#voice-endpoint").textContent())
          .contains("ORIGIN=https://voice.example", "ROOM=lounge");
      assertThat(page.locator("#voice-rooms").textContent()).contains("lounge", "revision 1");
      page.onDialog(dialog -> dialog.accept());
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Revoke")).click();
      page.getByText("lounge · revision 2 · REVOKED", new Page.GetByTextOptions().setExact(false))
          .waitFor();
    } finally {
      stop();
    }
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.MINUTES)
  void uploadsReleasedFleetAndPreservesAuthorizedEffectsAcrossPackagedHostRestarts()
      throws Exception {
    Files.createDirectories(diagnostics);
    Path workspace = Files.createDirectories(diagnostics.resolve("workspace"));
    Files.writeString(workspace.resolve("AGENT.md"), "Disposable released-module acceptance.");
    List<Release> releases = downloadReleases();
    try (CatalogReleaseProxy proxy =
            new CatalogReleaseProxy(
                diagnostics,
                releases.stream()
                    .filter(release -> release.moduleId().equals("zalava-module-time"))
                    .findFirst()
                    .orElseThrow()
                    .path());
        PostgreSQLContainer postgres =
            PostgreSqlTestDatabase.newContainer()
                .withDatabaseName("zalava_acceptance")
                .withUsername("zalava_acceptance")
                .withPassword(UUID.randomUUID().toString());
        Playwright playwright = Playwright.create();
        Browser browser =
            playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        BrowserContext admin = browser.newContext()) {
      catalogProxy = proxy;
      AcceptanceTiming.measure(
          diagnostics,
          "database-startup",
          () -> {
            postgres.start();
            return null;
          });
      Page page = admin.newPage();
      try {
        start(postgres, workspace, "dev");
        signIn(page, LOGIN, INITIAL_PASSWORD, true);
        try (BrowserContext anonymous = browser.newContext()) {
          APIResponse rejected =
              anonymous
                  .request()
                  .post(
                      baseUrl + "/modules/upload-installations",
                      RequestOptions.create().setMaxRedirects(0));
          assertThat(rejected.status()).isEqualTo(403);
          APIResponse protectedPage =
              anonymous
                  .request()
                  .get(baseUrl + "/modules", RequestOptions.create().setMaxRedirects(0));
          assertThat(protectedPage.status()).isEqualTo(302);
          assertThat(URI.create(protectedPage.headers().get("location")).getPath().split(";", 2)[0])
              .isEqualTo("/login");
        }
        page.navigate(baseUrl + "/zalava/accounts");
        page.locator("form[action='/zalava/accounts/create'] input[name=loginName]")
            .fill("released-member");
        page.locator("form[action='/zalava/accounts/create'] input[name=temporaryPassword]")
            .fill(INITIAL_PASSWORD);
        page.locator("#confirm-create-password").fill(INITIAL_PASSWORD);
        page.locator("form[action='/zalava/accounts/create'] select[name=role]")
            .selectOption("MEMBER");
        page.locator("form[action='/zalava/accounts/create'] button[type=submit]").click();
        try (BrowserContext member = browser.newContext()) {
          Page memberPage = member.newPage();
          signIn(memberPage, "released-member", INITIAL_PASSWORD, true);
          assertThat(member.request().get(baseUrl + "/modules").status()).isEqualTo(403);
          assertThat(member.request().get(baseUrl + "/api/zalava/modules").status()).isEqualTo(403);
          assertThat(post(member, memberPage, "/modules/catalog/refresh", Map.of()).status())
              .isEqualTo(403);
          assertThat(
                  post(
                          member,
                          memberPage,
                          "/modules/installation-requests",
                          Map.of("moduleId", "zalava-module-time", "version", "0.1.0-alpha.4"))
                      .status())
              .isEqualTo(403);
        }
        page.navigate(baseUrl + "/modules");
        if (page.locator("[data-module-developer-options]").getAttribute("open") == null) {
          page.locator("[data-module-developer-options] summary").click();
        }
        page.locator("input[name=moduleJar]")
            .setInputFiles(
                new FilePayload("invalid.jar", "application/java-archive", new byte[] {1}));
        page.locator("[data-action=upload-module]").click();
        page.locator("article.modules-message[role=alert]").waitFor();
        installFromCatalog(
            page,
            admin,
            releases.stream()
                .filter(release -> release.moduleId().equals("zalava-module-time"))
                .findFirst()
                .orElseThrow());
        for (Release release : releases) {
          if (release.moduleId().equals("zalava-module-time")) continue;
          page.navigate(baseUrl + "/modules");
          if (page.locator("[data-module-developer-options]").getAttribute("open") == null) {
            page.locator("[data-module-developer-options] summary").click();
          }
          page.locator("input[name=moduleJar]").setInputFiles(release.path());
          page.locator("[data-action=upload-module]").click();
          page.getByText("Uploaded " + release.moduleId() + " " + release.version() + " installed")
              .waitFor();
        }
        var jobEvidence = seedJobEvidence(postgres, workspace);
        assertJobEvidence(page, admin, browser, jobEvidence);
        stop();
        start(postgres, workspace, "dev");
        admin.clearCookies();
        signIn(page, LOGIN, PASSWORD, false);
        assertJobEvidence(page, admin, browser, jobEvidence);
        JsonNode modules =
            JSON.readTree(admin.request().get(baseUrl + "/api/zalava/modules").text());
        Path root = Files.createDirectories(workspace.resolve("filesystem-fixture"));
        Files.writeString(root.resolve("evidence.txt"), "Configured released filesystem");
        page.navigate(baseUrl + "/modules/zalava-module-filesystem");
        page.locator("textarea[name='configuration.filesystem-root.roots']")
            .fill(
                JSON.writeValueAsString(
                    List.of(
                        Map.of(
                            "id",
                            "acceptance",
                            "displayName",
                            "Acceptance fixture",
                            "path",
                            root.toString(),
                            "writable",
                            false))));
        page.getByRole(
                AriaRole.BUTTON,
                new Page.GetByRoleOptions().setName("Save configuration").setExact(true))
            .click();
        page.getByText("Configuration saved and applied. Start the module when ready.").waitFor();
        startModule(page, "zalava-module-filesystem");
        APIResponse file =
            invoke(
                admin, page, "filesystem-acceptance", "readFile", Map.of("path", "evidence.txt"));
        assertThat(file.status()).isEqualTo(200);
        assertThat(file.text()).contains("Configured released filesystem");
        startModule(page, "zalava-module-time");
        startModule(page, "zalava-module-shopping-list");
        APIResponse time = invoke(admin, page, "jdk-time", "current_time", Map.of("zoneId", "UTC"));
        assertThat(time.status()).isEqualTo(200);
        assertThat(JSON.readTree(time.text()).path("success").booleanValue()).isTrue();
        assertThat(time.text()).contains("UTC");
        APIResponse invalidTime =
            invoke(admin, page, "jdk-time", "current_time", Map.of("zoneId", "Invalid/Zone"));
        assertThat(invalidTime.status()).isEqualTo(200);
        assertThat(JSON.readTree(invalidTime.text()).path("success").booleanValue()).isFalse();
        assertThat(invalidTime.text()).contains("error");

        verifyReleasedHomeAssistantAction(admin, page, postgres, workspace);

        APIResponse denied =
            invoke(
                admin, page, "shopping-list-household", "add_item", Map.of("name", "Denied milk"));
        assertThat(denied.status()).isEqualTo(202);
        String deniedId = JSON.readTree(denied.text()).path("requestId").stringValue();
        assertThat(
                post(admin, page, "/api/zalava/permission-requests/" + deniedId + "/deny", Map.of())
                    .status())
            .isEqualTo(200);
        page.navigate(baseUrl + "/apps/zalava-module-shopping-list/shopping-list");
        assertThat(page.content()).doesNotContain("Denied milk");
        APIResponse pending =
            invoke(
                admin,
                page,
                "shopping-list-household",
                "add_item",
                Map.of("name", "SDK acceptance milk"));
        assertThat(pending.status()).isEqualTo(202);
        String requestId = JSON.readTree(pending.text()).path("requestId").stringValue();
        assertThat(
                post(
                        admin,
                        page,
                        "/api/zalava/permission-requests/" + requestId + "/allow",
                        Map.of())
                    .status())
            .isEqualTo(200);
        page.navigate(baseUrl + "/apps/zalava-module-shopping-list/shopping-list");
        page.getByText("SDK acceptance milk", new Page.GetByTextOptions().setExact(true)).waitFor();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("shopping-before-restart.png")));

        stop();
        start(postgres, workspace, "local-control");
        admin.clearCookies();
        signIn(page, LOGIN, PASSWORD, false);
        assertJobEvidence(page, admin, browser, jobEvidence);
        page.navigate(baseUrl + "/apps/zalava-module-shopping-list/shopping-list");
        page.getByText("SDK acceptance milk", new Page.GetByTextOptions().setExact(true)).waitFor();
        assertThat(admin.request().get(baseUrl + "/api/zalava/modules").status()).isEqualTo(404);
        page.locator("form:has(input[name=name][value='SDK acceptance milk']) input[type=checkbox]")
            .click();
        page.waitForURL(baseUrl + "/apps/zalava-module-shopping-list/shopping-list/items/bought");
        assertThat(page.locator("main").textContent()).contains("Bought SDK acceptance milk");
        page.getByText("SDK acceptance milk", new Page.GetByTextOptions().setExact(true))
            .waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN));
        stop();
        start(postgres, workspace, "local-control");
        admin.clearCookies();
        signIn(page, LOGIN, PASSWORD, false);
        assertJobEvidence(page, admin, browser, jobEvidence);
        page.navigate(baseUrl + "/apps/zalava-module-shopping-list/shopping-list");
        assertThat(page.content()).doesNotContain("SDK acceptance milk", "Denied milk");
        assertThat(Files.size(workspace.resolve("shopping-list.sqlite"))).isPositive();
        page.navigate(baseUrl + "/modules/zalava-module-filesystem");
        assertThat(
                page.locator("textarea[name='configuration.filesystem-root.roots']").inputValue())
            .contains(root.toString());
        // Keep the complete fleet assertion after independent journeys so release defects
        // do not conceal other failures. Missing/incompatible artifacts still fail this lane.
        for (Release release : releases) {
          assertThat(modules.toString())
              .as("released module loaded after restart: %s", release.moduleId())
              .contains(release.moduleId());
        }
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("shopping-after-restart.png")));
      } catch (Throwable failure) {
        try {
          Files.writeString(
              diagnostics.resolve("catalog-proxy-requests.txt"), catalogProxy.requests());
          page.screenshot(new Page.ScreenshotOptions().setPath(diagnostics.resolve("failure.png")));
          Files.writeString(diagnostics.resolve("failure.html"), page.content());
        } catch (RuntimeException ignored) {
          // Process logs remain available when the page is already closed.
        }
        throw failure;
      } finally {
        stop();
      }
    }
  }

  private JobEvidenceFixture seedJobEvidence(PostgreSQLContainer postgres, Path workspace)
      throws Exception {
    var dataSource =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    UUID accountId;
    try (var connection = dataSource.getConnection();
        var statement =
            connection.prepareStatement("SELECT id FROM zalava_account WHERE login_name = ?")) {
      statement.setString(1, LOGIN);
      try (var row = statement.executeQuery()) {
        assertThat(row.next()).isTrue();
        accountId = row.getObject(1, UUID.class);
      }
    }
    var actor = new Actor(new AccountId(accountId));
    var store = new ActorFileSystemTaskStore(workspace);
    var report = ActorTaskReference.newReference();
    var future = ActorTaskReference.newReference();
    String output = "# Packaged job report\nPersisted across real host process restarts.";
    store.save(
        actor,
        report,
        Task.newTask("Packaged saved report", "Restart fixture")
            .start()
            .recordAttemptResult(Task.Status.completed, output));
    store.save(actor, future, Task.newTask("Packaged future job", "Restart fixture"));
    var due = Instant.parse("2050-01-02T12:00:00Z");
    try (var storage = new PostgresStorageProvider(dataSource)) {
      storage.setJobMapper(new JobMapper(JsonMapperFactory.createJsonMapper()));
      var scheduler = new JobScheduler(storage);
      String token = new ActorTaskExecutionReference(actor, future).encode();
      scheduler.<TaskHandler>schedule(due, handler -> handler.executeTask(token, JobContext.Null));
    }
    return new JobEvidenceFixture(report.value(), future.value(), due, output);
  }

  private void verifyReleasedHomeAssistantAction(
      BrowserContext admin, Page page, PostgreSQLContainer postgres, Path workspace)
      throws Exception {
    WireMockServer ha = new WireMockServer(0);
    ha.start();
    try {
      ha.stubFor(
          get(urlEqualTo("/api/services"))
              .willReturn(
                  okJson(
                      "[{\"domain\":\"light\",\"services\":{\"turn_on\":{\"target\":{},\"fields\":{}}}}]")));
      ha.stubFor(
          get(urlEqualTo("/api/states/light.room"))
              .willReturn(okJson("{\"entity_id\":\"light.room\",\"state\":\"off\"}")));
      ha.stubFor(
          WireMock.post(urlEqualTo("/api/services/light/turn_on"))
              .withHeader("Authorization", equalTo("Bearer ha-fixture-secret"))
              .withRequestBody(equalToJson("{\"entity_id\":\"light.room\"}"))
              .willReturn(okJson("[]")));

      page.navigate(baseUrl + "/modules/zalava-module-home-assistant");
      page.locator("input[name='configuration.home-assistant.baseUrl']").fill(ha.baseUrl());
      page.locator("input[name='configuration.home-assistant.tokenRef']").fill("ha-fixture-token");
      page.locator("input[data-secret-replacement='home-assistant.tokenRef']")
          .fill("ha-fixture-secret");
      page.locator("#configuration button[type=submit]").first().click();
      page.getByText("Configuration saved and applied. Start the module when ready.").waitFor();
      startModule(page, "zalava-module-home-assistant");
      var dataSource =
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
      UUID accountId;
      try (var connection = dataSource.getConnection();
          var statement =
              connection.prepareStatement("SELECT id FROM zalava_account WHERE login_name = ?")) {
        statement.setString(1, LOGIN);
        try (var row = statement.executeQuery()) {
          assertThat(row.next()).isTrue();
          accountId = row.getObject(1, UUID.class);
        }
      }
      var args =
          Map.<String, Object>of("domain", "light", "action", "turn_on", "entityId", "light.room");
      var body =
          Map.<String, Object>of(
              "actorId",
              accountId.toString(),
              "confirmed",
              false,
              "attributes",
              Map.of(
                  "accountRole",
                  "ADMIN",
                  "permissionPolicyChannel",
                  "web",
                  "conversationId",
                  "released-ha"),
              "arguments",
              args);
      String endpoint =
          "/api/zalava/providers/home-assistant/tools/home_assistant_execute_action/invoke";
      APIResponse pending = post(admin, page, endpoint, body);
      assertThat(pending.status()).isEqualTo(202);
      ha.verify(0, postRequestedFor(urlEqualTo("/api/services/light/turn_on")));
      String requestId = JSON.readTree(pending.text()).path("requestId").stringValue();
      APIResponse allowed =
          post(
              admin,
              page,
              "/api/zalava/permission-requests/" + requestId + "/allow-tool",
              Map.of());
      assertThat(allowed.status()).isEqualTo(200);
      assertThat(JSON.readTree(allowed.text()).path("success").booleanValue()).isTrue();
      assertThat(allowed.text()).contains("physicalOutcomeVerified");
      ha.verify(1, postRequestedFor(urlEqualTo("/api/services/light/turn_on")));
      page.navigate(baseUrl + "/zalava/control");
      var policy =
          page.getByText(
              "Allow this exact request in this conversation until revoked or the provider restarts.");
      policy.waitFor();
      for (int width : List.of(390, 768, 1440)) {
        page.setViewportSize(width, 900);
        page.navigate(baseUrl + "/zalava/control");
        policy.waitFor();
        if (width <= 1024)
          page.waitForFunction(
              "() => getComputedStyle(document.querySelector('#zalava-product-navigation')).visibility === 'hidden'");
        policy.scrollIntoViewIfNeeded();
        assertThat(
                (Boolean)
                    page.locator(".exact-approval-details")
                        .first()
                        .evaluate("el => el.scrollWidth <= el.clientWidth"))
            .as("action details fit the %s px viewport", width)
            .isTrue();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("home-assistant-policy-" + width + ".png")));
      }
      page.setViewportSize(390, 900);
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Revoke"))
          .first()
          .focus();
      page.keyboard().press("Tab");
      assertThat(
              (Boolean)
                  page.locator("input[name=expiresAt]")
                      .first()
                      .evaluate("el => el === document.activeElement"))
          .as("keyboard can reach the policy expiry control")
          .isTrue();
      APIResponse broadPending =
          invoke(
              admin,
              page,
              "shopping-list-household",
              "add_item",
              Map.of("name", "Policy review fixture"));
      assertThat(broadPending.status()).isEqualTo(202);
      String broadId = JSON.readTree(broadPending.text()).path("requestId").asString();
      page.navigate(baseUrl + "/zalava/control");
      var broadCard =
          page.locator("article.card").filter(new Locator.FilterOptions().setHasText(broadId));
      PlaywrightAssertions.assertThat(
              broadCard.getByRole(
                  AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Always allow tool")))
          .isVisible();
      for (int width : List.of(390, 768, 1440)) {
        page.setViewportSize(width, 900);
        if (width <= 1024)
          page.waitForFunction(
              "() => getComputedStyle(document.querySelector('#zalava-product-navigation')).visibility === 'hidden'");
        broadCard.scrollIntoViewIfNeeded();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("generic-broad-policy-" + width + ".png")));
      }
      assertThat(
              post(admin, page, "/api/zalava/permission-requests/" + broadId + "/deny", Map.of())
                  .status())
          .isEqualTo(200);
      page.setViewportSize(1280, 720);
      APIResponse covered = post(admin, page, endpoint, body);
      assertThat(covered.status()).as("the exact-action grant works before restart").isEqualTo(200);
      assertThat(JSON.readTree(covered.text()).path("success").booleanValue()).isTrue();
      ha.verify(2, postRequestedFor(urlEqualTo("/api/services/light/turn_on")));
      page.navigate(baseUrl + "/modules/zalava-module-home-assistant");
      page.locator("form[action='/modules/zalava-module-home-assistant/stop'] button").click();
      startModule(page, "zalava-module-home-assistant");
      APIResponse afterRestart = post(admin, page, endpoint, body);
      assertThat(afterRestart.status())
          .as("a provider restart invalidates the previous exact-action grant")
          .isEqualTo(202);
      ha.verify(2, postRequestedFor(urlEqualTo("/api/services/light/turn_on")));
      String afterRestartId = JSON.readTree(afterRestart.text()).path("requestId").asString();
      assertThat(afterRestartId).isNotBlank();
      page.navigate(baseUrl + "/zalava/control");
      var requestCard =
          page.locator("article.card")
              .filter(new Locator.FilterOptions().setHasText(afterRestartId));
      var grantButton =
          requestCard.getByRole(
              AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Always allow this action"));
      var feedback = page.locator("#approval-outcome");
      captureApprovalState(page, grantButton, "pending");
      grantButton.focus();
      grantButton.press("Enter");
      PlaywrightAssertions.assertThat(feedback).containsText("The provider reported success.");
      PlaywrightAssertions.assertThat(feedback).isFocused();
      captureApprovalState(page, feedback, "success");
      APIResponse coveredBeforeHostRestart = post(admin, page, endpoint, body);
      assertThat(coveredBeforeHostRestart.status())
          .as("the replacement provider's new grant works before host restart")
          .isEqualTo(200);
      assertThat(JSON.readTree(coveredBeforeHostRestart.text()).path("success").booleanValue())
          .isTrue();
      ha.verify(4, postRequestedFor(urlEqualTo("/api/services/light/turn_on")));
      stop();
      String legacyId = UUID.randomUUID().toString();
      new FileSystemApprovalRequestStore(workspace)
          .save(
              new ZalavaToolApprovalRequests.Entry(
                  legacyId,
                  Instant.now().toString(),
                  null,
                  null,
                  null,
                  "legacy-fixture",
                  "legacy_write",
                  accountId.toString(),
                  Map.of("permissionPolicyChannel", "web"),
                  Map.of(),
                  List.of(),
                  true,
                  JSON.readTree("{}"),
                  "{}",
                  null,
                  ZalavaToolApprovalRequests.Decision.PENDING,
                  ZalavaToolApprovalRequests.ApprovalScope.ONCE));
      start(postgres, workspace, "dev");
      admin.clearCookies();
      signIn(page, LOGIN, PASSWORD, false);
      page.navigate(baseUrl + "/zalava/control");
      var legacyCard =
          page.locator("article.card").filter(new Locator.FilterOptions().setHasText(legacyId));
      PlaywrightAssertions.assertThat(legacyCard)
          .containsText("Policy scope unavailable; allow once or deny this request.");
      PlaywrightAssertions.assertThat(
              legacyCard.getByRole(
                  AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Always allow tool")))
          .hasCount(0);
      for (int width : List.of(390, 768, 1440)) {
        page.setViewportSize(width, 900);
        if (width <= 1024)
          page.waitForFunction(
              "() => getComputedStyle(document.querySelector('#zalava-product-navigation')).visibility === 'hidden'");
        legacyCard.scrollIntoViewIfNeeded();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("generic-unknown-policy-" + width + ".png")));
      }
      assertThat(
              post(admin, page, "/api/zalava/permission-requests/" + legacyId + "/deny", Map.of())
                  .status())
          .isEqualTo(200);
      page.setViewportSize(1280, 720);
      startModule(page, "zalava-module-home-assistant");
      APIResponse afterHostRestart = post(admin, page, endpoint, body);
      assertThat(afterHostRestart.status())
          .as("a host restart invalidates the previous exact-action grant")
          .isEqualTo(202);
      ha.verify(4, postRequestedFor(urlEqualTo("/api/services/light/turn_on")));
      String afterHostRestartId =
          JSON.readTree(afterHostRestart.text()).path("requestId").asString();
      assertThat(afterHostRestartId).isNotBlank();
      page.navigate(baseUrl + "/zalava/control");
      page.locator("article.card")
          .filter(new Locator.FilterOptions().setHasText(afterHostRestartId))
          .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Deny"))
          .click();
      PlaywrightAssertions.assertThat(feedback)
          .containsText("Permission denied. The action was not run.");
      ha.stubFor(
          get(urlEqualTo("/api/states/light.room"))
              .atPriority(1)
              .willReturn(okJson("{\"entity_id\":\"light.room\",\"state\":\"unavailable\"}")));
      APIResponse unavailable = post(admin, page, endpoint, body);
      assertThat(unavailable.status()).isEqualTo(202);
      String unavailableId = JSON.readTree(unavailable.text()).path("requestId").stringValue();
      page.navigate(baseUrl + "/zalava/control");
      page.locator("article.card")
          .filter(new Locator.FilterOptions().setHasText(unavailableId))
          .getByRole(
              AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Allow").setExact(true))
          .click();
      PlaywrightAssertions.assertThat(feedback)
          .containsText("The provider did not report success.");
      captureApprovalState(page, feedback, "failure");
      var deniedBody =
          Map.<String, Object>of(
              "actorId",
              accountId.toString(),
              "confirmed",
              false,
              "attributes",
              Map.of(
                  "accountRole",
                  "ADMIN",
                  "permissionPolicyChannel",
                  "web",
                  "conversationId",
                  "released-ha"),
              "arguments",
              Map.of("domain", "script", "action", "turn_on", "entityId", "script.all"));
      assertThat(post(admin, page, endpoint, deniedBody).status()).isEqualTo(501);
      ha.verify(4, postRequestedFor(urlEqualTo("/api/services/light/turn_on")));
    } finally {
      ha.stop();
    }
  }

  private void captureApprovalState(Page page, Locator focus, String state) {
    for (int width : List.of(390, 768, 1440)) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "() => getComputedStyle(document.querySelector('#zalava-product-navigation')).visibility === 'hidden'");
      focus.scrollIntoViewIfNeeded();
      assertThat(focus.boundingBox().x + focus.boundingBox().width).isLessThanOrEqualTo(width);
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("exact-approval-" + state + "-" + width + ".png")));
    }
  }

  private void assertJobEvidence(
      Page page, BrowserContext admin, Browser browser, JobEvidenceFixture fixture) {
    page.navigate(baseUrl + "/jobs");
    page.locator("[aria-labelledby='saved-reports-title']")
        .getByText("Packaged saved report", new Locator.GetByTextOptions().setExact(true))
        .waitFor();
    page.locator("[aria-labelledby='upcoming-jobs-title']")
        .getByText("Packaged future job", new Locator.GetByTextOptions().setExact(true))
        .waitFor();
    assertThat(page.locator("time[datetime='" + fixture.due() + "']").count()).isEqualTo(1);
    var download = admin.request().get(baseUrl + "/jobs/" + fixture.report() + "/artifacts/report");
    assertThat(download.status()).isEqualTo(200);
    assertThat(download.text()).isEqualTo(fixture.output());
    assertThat(download.headers().get("content-disposition")).contains("attachment");
    try (BrowserContext member = browser.newContext()) {
      var other = member.newPage();
      signIn(other, "released-member", PASSWORD, false);
      other.navigate(baseUrl + "/jobs");
      assertThat(other.locator("body").innerText())
          .doesNotContain("Packaged saved report", "Packaged future job");
      assertThat(
              member
                  .request()
                  .get(baseUrl + "/jobs/" + fixture.report() + "/artifacts/report")
                  .status())
          .isEqualTo(404);
    }
  }

  private record JobEvidenceFixture(String report, String future, Instant due, String output) {}

  @Test
  @Timeout(value = 5, unit = TimeUnit.MINUTES)
  void roomUsesReleasedSpeechAndListAfterRestartWithoutAnAccountSession() throws Exception {
    Files.createDirectories(diagnostics);
    Path workspace = Files.createDirectories(diagnostics.resolve("workspace"));
    Files.writeString(workspace.resolve("AGENT.md"), "Disposable voice test");
    // Only this loopback fixture simulates a TLS terminating reverse proxy.
    Files.writeString(
        workspace.resolve("application.properties"),
        """
        server.forward-headers-strategy=framework
        agent.voice.room-language=es
        agent.voice.room-commands.list.kind=SHARED_LIST_ADD
        agent.voice.room-commands.list.phrase=anota en la lista
        agent.voice.room-commands.list.provider=shopping-list-household
        agent.voice.room-commands.list.operation=add_item
        agent.voice.room-commands.list.item-field=name
        """);
    var releases =
        downloadReleases(Set.of("shopping-list", "speech-asr-openai", "speech-tts-openai"));
    assertThat(releases).hasSize(3);
    var speech = new WireMockServer(0);
    speech.start();
    try (PostgreSQLContainer postgres =
            PostgreSqlTestDatabase.newContainer()
                .withDatabaseName("voice_acceptance")
                .withUsername("voice_acceptance")
                .withPassword(UUID.randomUUID().toString());
        Playwright playwright = Playwright.create();
        Browser browser =
            playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        BrowserContext admin = browser.newContext()) {
      postgres.start();
      Page page = admin.newPage();
      start(postgres, workspace, "dev");
      signIn(page, LOGIN, INITIAL_PASSWORD, true);
      for (var release : releases) {
        page.navigate(baseUrl + "/modules");
        if (page.locator("[data-module-developer-options]").getAttribute("open") == null)
          page.locator("[data-module-developer-options] summary").click();
        page.locator("input[name=moduleJar]").setInputFiles(release.path());
        page.locator("[data-action=upload-module]").click();
        page.getByText("Uploaded " + release.moduleId() + " " + release.version() + " installed")
            .waitFor();
      }
      stop();
      start(postgres, workspace, "dev");
      admin.clearCookies();
      signIn(page, LOGIN, PASSWORD, false);
      for (String id :
          List.of("zalava-module-speech-asr-openai", "zalava-module-speech-tts-openai")) {
        page.navigate(baseUrl + "/modules/" + id);
        page.locator("input[name='configuration.services.baseUrl']").fill(speech.baseUrl() + "/v1");
        if (id.contains("-asr-")) {
          page.locator("input[name='configuration.services.language']").fill("es");
          for (int width : List.of(1440, 768, 390)) {
            page.setViewportSize(width, 900);
            if (width <= 1024) {
              page.waitForFunction(
                  "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
            }
            var language = page.locator("input[name='configuration.services.language']");
            language.scrollIntoViewIfNeeded();
            language.focus();
            assertThat(language.inputValue()).isEqualTo("es");
            page.screenshot(
                new Page.ScreenshotOptions()
                    .setPath(diagnostics.resolve("recognition-" + width + ".png")));
          }
          page.setViewportSize(1440, 900);
        }
        page.locator("#configuration button[type=submit]").first().click();
        page.getByText("Configuration saved and applied. Start the module when ready.").waitFor();
        startModule(page, id);
      }
      startModule(page, "zalava-module-shopping-list");
      var issue =
          roomAdminPost(
              admin,
              page,
              "issue",
              Map.of("room", "test-room", "revision", 0, "commands", List.of("list")));
      assertThat(issue.status()).isEqualTo(200);
      String token = JSON.readTree(issue.text()).path("token").stringValue();
      assertThat(token).hasSize(43);
      stop();
      start(postgres, workspace, "dev");
      admin.clearCookies();
      signIn(page, LOGIN, PASSWORD, false);
      byte[] silence = new byte[1920];
      for (int offset = 0; offset < silence.length; offset += 192) {
        ByteBuffer.wrap(silence).putInt(offset, 0xfff384c4);
      }
      speech.stubFor(
          WireMock.post(urlEqualTo("/v1/audio/transcriptions"))
              .withRequestBody(containing("name=\"language\"\r\n\r\nes"))
              .willReturn(okJson("{\"text\":\"Anota en la lista leche de avena.\"}")));
      speech.stubFor(
          WireMock.post(urlEqualTo("/v1/audio/speech"))
              .withRequestBody(containing("La solicitud se ha enviado."))
              .willReturn(aResponse().withHeader("Content-Type", "audio/mpeg").withBody(silence)));
      var reply = roomTurn(token);
      assertThat(reply.statusCode()).isEqualTo(200);
      assertThat(reply.body()).isEqualTo(silence);
      page.navigate(baseUrl + "/apps/zalava-module-shopping-list/shopping-list");
      page.getByText("leche de avena", new Page.GetByTextOptions().setExact(true)).waitFor();
      speech.stubFor(
          WireMock.post(urlEqualTo("/v1/audio/transcriptions"))
              .withRequestBody(containing("name=\"language\"\r\n\r\nes"))
              .willReturn(okJson("{\"text\":\"   \"}")));
      assertThat(roomTurn(token).statusCode()).isEqualTo(204);
      assertThat(
              roomAdminPost(admin, page, "revoke", Map.of("room", "test-room", "revision", 1))
                  .status())
          .isEqualTo(204);
      assertThat(roomTurn(token).statusCode()).isEqualTo(401);
      speech.verify(2, postRequestedFor(urlEqualTo("/v1/audio/transcriptions")));
      speech.verify(1, postRequestedFor(urlEqualTo("/v1/audio/speech")));
    } finally {
      speech.stop();
      stop();
    }
  }

  private APIResponse roomAdminPost(
      BrowserContext admin, Page page, String action, Map<String, Object> body) {
    page.navigate(baseUrl + "/modules");
    String csrf =
        admin.cookies(baseUrl).stream()
            .filter(c -> c.name.equals("XSRF-TOKEN"))
            .findFirst()
            .orElseThrow()
            .value;
    return admin
        .request()
        .post(
            baseUrl + "/api/voice/rooms/" + action,
            RequestOptions.create()
                .setHeader("X-XSRF-TOKEN", csrf)
                .setHeader("X-Forwarded-Proto", "https")
                .setMaxRedirects(0)
                .setData(body));
  }

  private HttpResponse<byte[]> roomTurn(String token) throws Exception {
    byte[] wav =
        ByteBuffer.allocate(5164)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".getBytes(StandardCharsets.US_ASCII))
            .putInt(5156)
            .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
            .putInt(16)
            .putShort((short) 1)
            .putShort((short) 1)
            .putInt(16000)
            .putInt(32000)
            .putShort((short) 2)
            .putShort((short) 16)
            .put("data".getBytes(StandardCharsets.US_ASCII))
            .putInt(5120)
            .array();
    return HttpClient.newHttpClient()
        .send(
            HttpRequest.newBuilder(URI.create(baseUrl + "/api/voice/room/turn"))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .header("X-Zalava-Room", "test-room")
                .header("X-Forwarded-Proto", "https")
                .header("Content-Type", "audio/wav")
                .POST(HttpRequest.BodyPublishers.ofByteArray(wav))
                .build(),
            HttpResponse.BodyHandlers.ofByteArray());
  }

  private List<Release> downloadReleases() throws Exception {
    return downloadReleases(Set.of());
  }

  private List<Release> downloadReleases(Set<String> selected) throws Exception {
    return AcceptanceTiming.measure(
        diagnostics, "released-artifact-downloads", () -> downloadReleasesMeasured(selected));
  }

  private List<Release> downloadReleasesMeasured(Set<String> selected) throws Exception {
    Properties pins = new Properties();
    try (var input = getClass().getResourceAsStream("/released-modules.properties")) {
      assertThat(input).as("immutable released-module pins").isNotNull();
      pins.load(input);
    }
    assertThat(pins).hasSize(14);
    List<Release> result = new ArrayList<>();
    for (String name :
        pins.stringPropertyNames().stream()
            .filter(name -> selected.isEmpty() || selected.contains(name))
            .sorted()
            .toList()) {
      String[] pin = pins.getProperty(name).split(",");
      String moduleId = "zalava-module-" + name;
      String asset = moduleId + "-" + pin[0] + ".jar";
      URI uri =
          URI.create(
              "https://github.com/Zalava/"
                  + moduleId
                  + "/releases/download/v"
                  + pin[0]
                  + "/"
                  + asset);
      result.add(
          AcceptanceTiming.measure(
              diagnostics,
              "artifact-" + moduleId,
              () -> {
                HttpResponse<byte[]> response = download(uri);
                assertThat(response.statusCode()).as("released artifact %s", uri).isEqualTo(200);
                String digest =
                    HexFormat.of()
                        .formatHex(MessageDigest.getInstance("SHA-256").digest(response.body()));
                assertThat(digest).as("immutable digest %s", moduleId).isEqualTo(pin[1]);
                Path path = diagnostics.resolve(asset);
                Files.write(path, response.body());
                return new Release(moduleId, pin[0], path);
              }));
    }
    return result;
  }

  private HttpResponse<byte[]> download(URI uri) throws Exception {
    return download(http, uri, diagnostics, 1000);
  }

  static HttpResponse<byte[]> download(HttpClient http, URI uri, Path diagnostics, long retryDelay)
      throws IOException, InterruptedException {
    HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).GET().build();
    for (int attempt = 1; ; attempt++) {
      HttpResponse<byte[]> response;
      try {
        response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
      } catch (IOException failure) {
        if (attempt == 3) {
          throw failure;
        }
        Files.writeString(
            diagnostics.resolve("download-retries.log"),
            uri + " attempt=" + attempt + " error=" + failure + "\n",
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND);
        Thread.sleep(retryDelay * attempt);
        continue;
      }
      if (attempt == 3 || !List.of(502, 503, 504).contains(response.statusCode())) {
        return response;
      }
      Files.writeString(
          diagnostics.resolve("download-retries.log"),
          uri + " attempt=" + attempt + " status=" + response.statusCode() + "\n",
          StandardOpenOption.CREATE,
          StandardOpenOption.APPEND);
      Thread.sleep(retryDelay * attempt);
    }
  }

  private ProcessBuilder hostProcessBuilder(String... command) {
    List<String> arguments = new ArrayList<>(List.of(command));
    if (catalogProxy == null) {
      arguments.removeIf(
          argument ->
              argument.startsWith("-Dhttps.proxy")
                  || argument.startsWith("-Djavax.net.ssl.trustStore"));
    }
    if (ociImage != null) {
      ociContainer = "zalava-oci-fleet-" + UUID.randomUUID();
      List<String> docker =
          new ArrayList<>(
              List.of(
                  "docker",
                  "run",
                  "--rm",
                  "--name",
                  ociContainer,
                  "--network",
                  "host",
                  "--memory",
                  "2g",
                  "--cpus",
                  "2",
                  "--user",
                  fixtureUser(),
                  "--group-add",
                  "1001",
                  "--volume",
                  diagnostics + ":" + diagnostics));
      if (catalogProxy != null) {
        try {
          Path bindings =
              Files.createDirectories(diagnostics.resolve("certificate-bindings/proxy"));
          Files.writeString(bindings.resolve("type"), "ca-certificates");
          KeyStore trust = KeyStore.getInstance("PKCS12");
          try (var input = Files.newInputStream(catalogProxy.trustStore())) {
            trust.load(input, "fixture".toCharArray());
          }
          byte[] certificate = trust.getCertificate(trust.aliases().nextElement()).getEncoded();
          Files.writeString(
              bindings.resolve("proxy.pem"),
              "-----BEGIN CERTIFICATE-----\n"
                  + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(certificate)
                  + "\n-----END CERTIFICATE-----\n");
          docker.addAll(List.of("--env", "SERVICE_BINDING_ROOT=" + bindings.getParent()));
        } catch (Exception failure) {
          throw new IllegalStateException(
              "Unable to prepare the disposable OCI certificate binding", failure);
        }
      }
      List<String> javaOptions = new ArrayList<>();
      for (String argument : arguments) {
        if (argument.startsWith("--")) {
          int equals = argument.indexOf('=');
          String key =
              argument
                  .substring(2, equals)
                  .replace('.', '_')
                  .replace('-', '_')
                  .toUpperCase(Locale.ROOT);
          docker.addAll(List.of("--env", key + argument.substring(equals)));
        } else if (argument.startsWith("-D") || argument.startsWith("-X")) {
          if (!argument.startsWith("-Djavax.net.ssl.trustStore")) javaOptions.add(argument);
        }
      }
      docker.addAll(
          List.of(
              "--env",
              "JAVA_TOOL_OPTIONS="
                  + (Boolean.parseBoolean(System.getProperty("oci.aot", "true"))
                      ? "-XX:AOTMode=on "
                      : "")
                  + String.join(" ", javaOptions),
              ociImage));
      if (ociCompose) {
        try {
          ociComposeFleet = new OciComposeFleet(ociImage, diagnostics, docker);
          ociContainer = null;
        } catch (Exception failure) {
          throw new IllegalStateException(
              "Unable to prepare the disposable Compose fleet", failure);
        }
      }
      arguments = docker;
    }
    ProcessBuilder builder =
        ociComposeFleet == null ? new ProcessBuilder(arguments) : ociComposeFleet.processBuilder();
    if (ociComposeFleet == null) {
      builder
          .environment()
          .keySet()
          .removeIf(
              key ->
                  key.startsWith("SPRING_")
                      || key.startsWith("AGENT_")
                      || key.startsWith("ZALAVA_")
                      || key.startsWith("SEA_")
                      || key.startsWith("JOBRUNR_"));
    }
    return builder;
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.MINUTES)
  void discoversPublicDefaultsAndInstallsReleasedModuleAcrossRestart() throws Exception {
    Files.createDirectories(diagnostics);
    Path workspace = Files.createDirectories(diagnostics.resolve("workspace"));
    Files.writeString(workspace.resolve("AGENT.md"), "Disposable public catalog acceptance.");
    // Keep the production public default URLs and real released artifact, while
    // resolving immutable module-owned metadata through the existing HTTPS fixture.
    Release releasedTime = downloadReleases(Set.of("time")).getFirst();
    try (CatalogReleaseProxy proxy = new CatalogReleaseProxy(diagnostics, releasedTime.path());
        PostgreSQLContainer postgres =
            PostgreSqlTestDatabase.newContainer()
                .withDatabaseName("zalava_public_catalog")
                .withUsername("zalava_public_catalog")
                .withPassword(UUID.randomUUID().toString());
        Playwright playwright = Playwright.create();
        Browser browser =
            playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        BrowserContext admin = browser.newContext()) {
      catalogProxy = proxy;
      AcceptanceTiming.measure(
          diagnostics,
          "database-startup",
          () -> {
            postgres.start();
            return null;
          });
      Page page = admin.newPage();
      try {
        start(postgres, workspace, "dev");
        signIn(page, LOGIN, INITIAL_PASSWORD, true);
        page.navigate(baseUrl + "/modules");
        page.locator("[data-action=refresh-catalog]").click();
        assertThat(page.locator("main").textContent()).contains("Catalog refreshed:");
        page.navigate(baseUrl + "/modules/zalava-module-time");
        String version = page.locator("[data-release-version]").inputValue();
        assertThat(version).isNotBlank();
        Files.writeString(diagnostics.resolve("public-release-version.txt"), version);
        page.locator("[data-action=request-installation]").click();
        page.navigate(baseUrl + "/monitoring#module-installations");
        page.locator("[data-installation-history]")
            .filter(new Locator.FilterOptions().setHasText("SUCCEEDED"))
            .waitFor();
        startModule(page, "zalava-module-time");
        assertThat(page.locator("main").textContent()).contains("zalava-module-time");
        page.screenshot(
            new Page.ScreenshotOptions().setPath(diagnostics.resolve("public-installation.png")));
        stop();
        admin.clearCookies();
        start(postgres, workspace, "dev");
        signIn(page, LOGIN, PASSWORD, false);
        page.navigate(baseUrl + "/modules/zalava-module-time");
        assertThat(page.locator("main").textContent()).contains("zalava-module-time", version);
        startModule(page, "zalava-module-time");
        APIResponse time = invoke(admin, page, "jdk-time", "current_time", Map.of("zoneId", "UTC"));
        assertThat(time.status()).isEqualTo(200);
        assertThat(time.text()).contains("UTC");
        page.screenshot(
            new Page.ScreenshotOptions().setPath(diagnostics.resolve("public-restart.png")));
      } catch (Throwable failure) {
        Files.writeString(diagnostics.resolve("public-catalog-failure.html"), page.content());
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("public-catalog-failure.png"))
                .setFullPage(true));
        throw failure;
      } finally {
        stop();
      }
    }
  }

  @Test
  // This journey exercises multiple module, permission and restart flows on a real host.
  // Keep the overall bound aligned with the other packaged-host journeys; each
  // host startup and browser operation still has its own shorter timeout.
  @Timeout(value = 10, unit = TimeUnit.MINUTES)
  void persistsProviderFromSettingsAcrossPackagedHostRestartAndAnswersChat() throws Exception {
    Files.createDirectories(diagnostics);
    Path workspace = Files.createDirectories(diagnostics.resolve("workspace"));
    Files.writeString(workspace.resolve("AGENT.md"), "Disposable native-provider acceptance.");
    WireMockServer modelServer = new WireMockServer(0);
    modelServer.start();
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(
                        """
            data: {"id":"fixture","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Native fixture answer"},"finish_reason":null}]}

            data: {"id":"fixture","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: [DONE]

            """)));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(1)
            .withRequestBody(
                matchingJsonPath(
                    "$.messages[?(@.role == 'user')].content", containing("amber-larch-1013")))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(
                        """
            data: {"id":"pdf-fixture","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Your PDF code is amber-larch-1013."},"finish_reason":null}]}

            data: {"id":"pdf-fixture","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: [DONE]

            """)));
    try (PostgreSQLContainer postgres =
            PostgreSqlTestDatabase.newContainer()
                .withDatabaseName("provider_acceptance")
                .withUsername("provider_acceptance")
                .withPassword(UUID.randomUUID().toString());
        Playwright playwright = Playwright.create();
        Browser browser =
            playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        BrowserContext admin = browser.newContext()) {
      AcceptanceTiming.measure(
          diagnostics,
          "database-startup",
          () -> {
            postgres.start();
            return null;
          });
      Page page = admin.newPage();
      page.onPageError(
          error -> {
            try {
              Files.writeString(
                  diagnostics.resolve("browser-errors.private.txt"),
                  error + "\n",
                  StandardOpenOption.CREATE,
                  StandardOpenOption.APPEND);
            } catch (Exception ignored) {
            }
          });

      try {
        start(postgres, workspace, "test");
        signIn(page, LOGIN, INITIAL_PASSWORD, true);
        page.waitForURL("**/chat");
        assertThat(page.locator("#message").isDisabled()).isTrue();
        page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Set up a provider"))
            .click();
        page.locator("#provider-choice").selectOption("openai-compatible");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Choose provider"))
            .click();
        page.locator("input[name=model]").fill("fixture-model");
        page.locator("input[name=apiKey]").fill("fixture-key");
        page.locator("input[name=baseUrl]").fill(modelServer.baseUrl() + "/v1");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save provider"))
            .click();
        page.getByText(
                "Provider configuration saved and applied.",
                new Page.GetByTextOptions().setExact(false))
            .waitFor();
        assertThat(page.locator("input[name=apiKey]").inputValue()).isEmpty();
        for (int width : new int[] {1440, 768, 390}) {
          page.setViewportSize(width, 900);
          if (width <= 1024)
            page.waitForFunction(
                "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
          assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
              .isTrue();
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setPath(diagnostics.resolve("provider-applied-" + width + ".png"))
                  .setFullPage(true));
        }
        page.navigate(baseUrl + "/chat");
        page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
        assertThat(page.locator("#message").isDisabled()).isFalse();
        assertThat(page.locator(".provider-notice").count()).isZero();
        page.locator("#message").fill("Hello before restarting");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
            .click();
        page.locator(".message.assistant").getByText("Native fixture answer").waitFor();
        modelServer.verify(
            postRequestedFor(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(matchingJsonPath("$.model", equalTo("fixture-model"))));
        page.navigate(baseUrl + "/settings?section=provider");
        page.locator("input[name=model]").fill("updated-fixture-model");
        // Blank credential preserves the saved secret and must not block native form submission.
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save provider"))
            .click();
        page.getByText(
                "Provider configuration saved and applied.",
                new Page.GetByTextOptions().setExact(false))
            .waitFor();
        page.navigate(baseUrl + "/chat");
        page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
            .click();
        page.locator("#message").fill("Use the updated model immediately");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
            .click();
        page.locator(".message.assistant").getByText("Native fixture answer").waitFor();
        modelServer.verify(
            postRequestedFor(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(matchingJsonPath("$.model", equalTo("updated-fixture-model")))
                .withHeader("Authorization", equalTo("Bearer fixture-key")));
        for (int width : new int[] {1440, 768, 390}) {
          page.setViewportSize(width, 900);
          if (width <= 1024)
            page.waitForFunction(
                "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setPath(diagnostics.resolve("chat-live-provider-" + width + ".png"))
                  .setFullPage(true));
        }
        Release tika = downloadReleases(Set.of("tika")).getFirst();
        page.navigate(baseUrl + "/modules");
        if (page.locator("[data-module-developer-options]").getAttribute("open") == null) {
          page.locator("[data-module-developer-options] summary").click();
        }
        page.locator("input[name=moduleJar]").setInputFiles(tika.path());
        page.locator("[data-action=upload-module]").click();
        page.getByText("Uploaded " + tika.moduleId() + " " + tika.version() + " installed")
            .waitFor();
        // Use the production Actuator context restart with no external dispatcher.
        long pid = process.pid();
        page.navigate(baseUrl + "/modules");
        assertThat(page.locator("[data-action=restart-zalava]").isEnabled()).isTrue();
        assertThat(page.locator("[data-zalava-restart-status]").textContent())
            .contains("Restart Zalava to apply module changes.");
        for (int width : new int[] {1440, 768, 390}) {
          page.setViewportSize(width, 900);
          if (width <= 1024)
            page.waitForFunction(
                "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
          assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
              .isTrue();
          assertThat(
                  (Boolean)
                      page.locator("[data-surface-module]")
                          .first()
                          .evaluate("e => e.scrollWidth<=e.clientWidth"))
              .as("installed module remains contained inside its compact row at %s", width)
              .isTrue();
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setPath(diagnostics.resolve("application-restart-ready-" + width + ".png"))
                  .setFullPage(true));
        }
        // The response may finish before or during server shutdown; poll durable completion.
        try {
          page.locator("[data-action=restart-zalava]").click();
        } catch (PlaywrightException restarting) {
          assertThat(process.isAlive()).isTrue();
        }
        Path restartJournal =
            workspace
                .resolveSibling(workspace.getFileName() + "-application-control")
                .resolve("zalava-runtime-restart/request.properties");
        long restartDeadline = System.nanoTime() + Duration.ofSeconds(120).toNanos();
        boolean completed = false;
        while (System.nanoTime() < restartDeadline) {
          assertThat(process.isAlive()).as("Actuator restart retains the packaged JVM").isTrue();
          if (Files.isRegularFile(restartJournal)) {
            Properties status = new Properties();
            try (var input = Files.newInputStream(restartJournal)) {
              status.load(input);
            }
            if ("COMPLETED".equals(status.getProperty("phase"))) {
              try {
                if (http.send(
                            HttpRequest.newBuilder(URI.create(baseUrl + "/login"))
                                .timeout(Duration.ofSeconds(2))
                                .GET()
                                .build(),
                            HttpResponse.BodyHandlers.discarding())
                        .statusCode()
                    == 200) {
                  completed = true;
                  break;
                }
              } catch (IOException notReady) {
                /* Context still opening its web server. */
              }
            }
          }
          Thread.sleep(250);
        }
        assertThat(completed).as("Actuator context restart completes").isTrue();
        try {
          page.waitForURL("**/login");
        } catch (PlaywrightException failure) {
          Files.writeString(diagnostics.resolve("restart-failure.html"), page.content());
          Files.writeString(diagnostics.resolve("restart-failure-url.txt"), page.url());
          page.screenshot(
              new Page.ScreenshotOptions().setPath(diagnostics.resolve("restart-failure.png")));
          if (page.locator("[data-restart-previous]").count() > 0) {
            String previous =
                page.locator("[data-restart-previous]").getAttribute("data-restart-previous");
            Files.writeString(
                diagnostics.resolve("restart-status.json"),
                admin.request().get(baseUrl + "/restart-status?previous=" + previous).text());
          }
          throw failure;
        }
        assertThat(page.locator("input[name=username]").isVisible()).isTrue();
        assertThat(process.pid()).isEqualTo(pid);
        assertThat(workspace.resolve("zalava-runtime-restart/request.properties")).doesNotExist();
        admin.clearCookies();
        signIn(page, LOGIN, PASSWORD, false);
        page.navigate(baseUrl + "/modules");
        assertThat(
                page.locator("[data-zalava-restart-status]")
                    .getAttribute("data-zalava-restart-status"))
            .isEqualTo("COMPLETED");
        for (int width : new int[] {1440, 768, 390}) {
          page.setViewportSize(width, 900);
          if (width <= 1024)
            page.waitForFunction(
                "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setPath(diagnostics.resolve("application-restart-completed-" + width + ".png"))
                  .setFullPage(true));
        }
        page.navigate(baseUrl + "/chat");
        page.waitForURL("**/chat");
        page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
        assertThat(page.locator("#message").isDisabled()).isFalse();
        assertThat(page.locator(".provider-notice").count()).isZero();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
            .click();
        page.locator("#message").fill("Hello local fixture");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
            .click();
        page.getByText("Native fixture answer", new Page.GetByTextOptions().setExact(true))
            .waitFor();
        modelServer.verify(
            postRequestedFor(urlEqualTo("/v1/chat/completions"))
                .withHeader("Authorization", equalTo("Bearer fixture-key"))
                .withRequestBody(matchingJsonPath("$.model", equalTo("updated-fixture-model")))
                .withRequestBody(matchingJsonPath("$.stream", equalTo("true"))));
        startModule(page, "zalava-module-tika");
        page.navigate(baseUrl + "/chat");
        page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
            .click();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("File options"))
            .click();
        var chooser =
            page.waitForFileChooser(
                () ->
                    page.getByRole(
                            AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Attach files"))
                        .click());
        String pdfFact = "The PDF acceptance code is amber-larch-1013.";
        chooser.setFiles(
            new FilePayload(
                "acceptance.pdf", "application/pdf", DigitalPdfFixture.withText(pdfFact)));
        page.locator("[data-testid=composer] .attachment-chip")
            .getByText("acceptance.pdf")
            .waitFor();
        page.locator("#message").fill("What code does my PDF contain?");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
            .click();
        try {
          page.getByText(
                  "Your PDF code is amber-larch-1013.", new Page.GetByTextOptions().setExact(true))
              .waitFor();
        } catch (PlaywrightException failure) {
          Files.writeString(diagnostics.resolve("pdf-failure.html"), page.content());
          page.screenshot(
              new Page.ScreenshotOptions().setPath(diagnostics.resolve("pdf-failure.png")));
          Files.writeString(
              diagnostics.resolve("model-requests.private.txt"),
              modelServer.getAllServeEvents().stream()
                  .map(event -> event.getRequest().getBodyAsString())
                  .reduce("", (left, right) -> left + "\n" + right));
          throw failure;
        }
        modelServer.verify(
            postRequestedFor(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(
                    matchingJsonPath(
                        "$.messages[?(@.role == 'user')].content",
                        containing("amber-larch-1013"))));
        String pdfConversation = activeConversationId(page);
        page.reload();
        page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
        selectConversationFromSidebar(page, pdfConversation);
        page.locator(".message.user .attachment-chip").getByText("acceptance.pdf").waitFor();
        assertThat(page.locator(".message.user p").allTextContents())
            .containsExactly("What code does my PDF contain?");
        assertThat(page.locator(".message.user").innerText())
            .doesNotContain("sha256", "bytes", "amber-larch-1013");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("chat-released-tika-pdf.png")));
        page.navigate(baseUrl + "/settings?section=provider");
        assertThat(
                page.getByText("Restart required", new Page.GetByTextOptions().setExact(true))
                    .count())
            .isZero();
        assertThat(page.locator("input[name=model]").inputValue())
            .isEqualTo("updated-fixture-model");
        assertThat(page.locator("input[name=apiKey]").inputValue()).isEmpty();
        Release timeRelease = downloadReleases(Set.of("time")).getFirst();
        page.navigate(baseUrl + "/modules");
        page.locator("[data-module-developer-options] summary").click();
        page.locator("input[name=moduleJar]").setInputFiles(timeRelease.path());
        page.locator("[data-action=upload-module]").click();
        page.getByText(
                "Uploaded " + timeRelease.moduleId() + " " + timeRelease.version() + " installed")
            .waitFor();
        Release shoppingRelease = downloadReleases(Set.of("shopping-list")).getFirst();
        page.locator("[data-module-developer-options] summary").click();
        page.locator("input[name=moduleJar]").setInputFiles(shoppingRelease.path());
        page.locator("[data-action=upload-module]").click();
        page.getByText(
                "Uploaded "
                    + shoppingRelease.moduleId()
                    + " "
                    + shoppingRelease.version()
                    + " installed")
            .waitFor();
        Release homeAssistantRelease = downloadReleases(Set.of("home-assistant")).getFirst();
        page.locator("[data-module-developer-options] summary").click();
        page.locator("input[name=moduleJar]").setInputFiles(homeAssistantRelease.path());
        page.locator("[data-action=upload-module]").click();
        page.getByText(
                "Uploaded "
                    + homeAssistantRelease.moduleId()
                    + " "
                    + homeAssistantRelease.version()
                    + " installed")
            .waitFor();
        stop();
        admin.clearCookies();
        start(postgres, workspace, "dev");
        signIn(page, LOGIN, PASSWORD, false);
        startModule(page, "zalava-module-time");
        startModule(page, "zalava-module-shopping-list");
        page.navigate(baseUrl + "/zalava/accounts");
        String clockMember = "released-clock-member";
        page.locator("#create-login").fill(clockMember);
        page.locator("#create-password").fill(INITIAL_PASSWORD);
        page.locator("#confirm-create-password").fill(INITIAL_PASSWORD);
        page.getByRole(
                AriaRole.BUTTON,
                new Page.GetByRoleOptions().setName("Create account").setExact(true))
            .click();
        page.navigate(baseUrl + "/zalava/accounts/tool-defaults");
        var clockDefault = page.locator("[data-tool-access='jdk-time:current_time']");
        assertThat(
                clockDefault
                    .getByRole(
                        AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save default"))
                    .isVisible())
            .isTrue();
        clockDefault.locator("select[name=membersAllowed]").selectOption("true");
        clockDefault
            .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save default"))
            .click();
        String clockCallback = ZalavaToolCallbackNames.forTool("jdk-time", "current_time");
        String clockCall =
            """
            data: {"id":"clock","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"released-clock-call","type":"function","function":{"name":"%s","arguments":%s}}]},"finish_reason":null}]}

            data: {"id":"clock","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

            data: [DONE]

            """
                .formatted(
                    clockCallback,
                    JSON.writeValueAsString(JSON.writeValueAsString(Map.of("zoneId", "UTC"))));
        modelServer.stubFor(
            WireMock.post(urlEqualTo("/v1/chat/completions"))
                .atPriority(2)
                .withRequestBody(
                    matchingJsonPath(
                        "$.messages[?(@.role == 'user')].content",
                        containing("Released Time UTC check")))
                .willReturn(
                    aResponse()
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody(clockCall)));
        modelServer.stubFor(
            WireMock.post(urlEqualTo("/v1/chat/completions"))
                .atPriority(1)
                .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
                .willReturn(
                    aResponse()
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody(
                            """
            data: {"id":"clock-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Released Time call completed"},"finish_reason":null}]}

            data: {"id":"clock-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: [DONE]

            """)));
        try (var memberContext = browser.newContext()) {
          Page memberPage = memberContext.newPage();
          signIn(memberPage, clockMember, INITIAL_PASSWORD, true);
          memberPage.navigate(baseUrl + "/chat");
          memberPage.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
          memberPage.locator("#message").fill("Released Time UTC check");
          memberPage
              .getByRole(
                  AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
              .click();
          memberPage
              .getByText("Released Time call completed", new Page.GetByTextOptions().setExact(true))
              .waitFor();
          var answer = memberPage.locator(".message.assistant").last();
          openDetails(answer);
          memberPage.locator("#chat-inspector .answer-tool > summary").click();
          assertThat(memberPage.locator("#chat-inspector").innerText())
              .contains("jdk-time", "current_time", "zoneId", "UTC", "instant");
          memberPage.reload();
          memberPage.locator("#chat-inspector .answer-tool > summary").click();
          assertThat(memberPage.locator("#chat-inspector").innerText())
              .contains("jdk-time", "instant");
          memberPage.screenshot(
              new Page.ScreenshotOptions()
                  .setPath(diagnostics.resolve("released-time-member-inline.png")));
        }
        proveReleasedHomeAssistantChat(page, browser, modelServer, postgres, workspace);
        proveDirectShoppingApprovals(page, modelServer);
        proveChatConfirmationSettings(page, browser, modelServer);
        proveUnifiedPermissions(page, modelServer);
        Path skillDirectory = Files.createDirectories(workspace.resolve("skills/qa-private-skill"));
        Files.writeString(
            skillDirectory.resolve("SKILL.md"),
            """
            ---
            name: qa-private-skill
            description: confidential-description-451
            version: 1.0.0
            ---
            Private skill body: confidential-skill-body-672.
            """);
        stop();
        start(postgres, workspace, "local-control", true);
        page.context().clearCookies();
        signIn(page, LOGIN, PASSWORD, false);
        proveKnowledgeReadConfirmation(page, modelServer);
        proveHostCallbackConfirmation(page, modelServer);
        proveSkillConfirmation(page, modelServer);
      } finally {
        stop();
      }
    } finally {
      modelServer.stop();
    }
  }

  private void proveReleasedHomeAssistantChat(
      Page page,
      Browser browser,
      WireMockServer modelServer,
      PostgreSQLContainer postgres,
      Path workspace)
      throws Exception {
    page.setViewportSize(1440, 900);
    try (var ha = new HomeAssistantDiscoveryFixture("ha-chat-secret")) {
      page.navigate(baseUrl + "/modules/zalava-module-home-assistant");
      page.locator("input[name='configuration.home-assistant.baseUrl']").fill(ha.baseUrl());
      page.locator("input[name='configuration.home-assistant.tokenRef']").fill("ha-chat-token");
      page.locator("input[data-secret-replacement='home-assistant.tokenRef']")
          .fill("ha-chat-secret");
      page.locator("#configuration button[type=submit]").first().click();
      page.getByText("Configuration saved and applied. Start the module when ready.").waitFor();
      startModule(page, "zalava-module-home-assistant");

      String discoveryMarker = "Find the room light in the living room and its actions";
      String entityCallback =
          ZalavaToolCallbackNames.forTool("home-assistant", "home_assistant_entities");
      String actionsCallback =
          ZalavaToolCallbackNames.forTool("home-assistant", "home_assistant_actions");
      String discoveryCalls =
          """
          data: {"id":"ha-discovery","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"ha-entities","type":"function","function":{"name":"%s","arguments":%s}},{"index":1,"id":"ha-actions","type":"function","function":{"name":"%s","arguments":"{}"}}]},"finish_reason":null}]}

          data: {"id":"ha-discovery","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

          data: [DONE]

          """
              .formatted(
                  entityCallback,
                  JSON.writeValueAsString(
                      JSON.writeValueAsString(
                          Map.of("area", "Living room", "domain", "light", "query", "Room light"))),
                  actionsCallback);
      modelServer.stubFor(
          WireMock.post(urlEqualTo("/v1/chat/completions"))
              .atPriority(-3)
              .withRequestBody(
                  matchingJsonPath(
                      "$.messages[?(@.role == 'user')].content", containing(discoveryMarker)))
              .willReturn(
                  aResponse()
                      .withHeader("Content-Type", "text/event-stream")
                      .withBody(discoveryCalls)));
      modelServer.stubFor(
          WireMock.post(urlEqualTo("/v1/chat/completions"))
              .atPriority(-4)
              .withRequestBody(
                  matchingJsonPath(
                      "$.messages[?(@.role == 'user')].content", containing(discoveryMarker)))
              .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
              .willReturn(
                  aResponse()
                      .withHeader("Content-Type", "text/event-stream")
                      .withBody(
                          """
          data: {"id":"ha-discovered","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Which room light do you mean?"},"finish_reason":null}]}

          data: {"id":"ha-discovered","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

          data: [DONE]

          """)));
      page.navigate(baseUrl + "/chat");
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
          .click();
      page.locator("#message").fill(discoveryMarker);
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      page.getByText("Which room light do you mean?").waitFor();
      assertThat(ha.stateLists()).isEqualTo(1);
      assertThat(ha.serviceLists()).isEqualTo(1);
      assertThat(ha.actionRequests()).hasSize(0);
      modelServer.verify(
          postRequestedFor(urlEqualTo("/v1/chat/completions"))
              .withRequestBody(containing("light.room"))
              .withRequestBody(containing("light.denied"))
              .withRequestBody(containing("turn_on"))
              .withRequestBody(containing("Warm scene"))
              .withRequestBody(notContaining("light.other_area"))
              .withRequestBody(notContaining("light.registry_only")));
      for (int width : new int[] {1440, 768, 390}) {
        page.setViewportSize(width, 900);
        if (width <= 1024) {
          page.waitForFunction(
              "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
        }
        var clarification = page.getByText("Which room light do you mean?");
        clarification.scrollIntoViewIfNeeded();
        assertThat((Boolean) clarification.evaluate("e => e.scrollWidth <= e.clientWidth"))
            .isTrue();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("home-assistant-clarification-" + width + ".png")));
      }
      page.setViewportSize(1440, 900);
      APIResponse lookup =
          post(
              page.context(),
              page,
              "/api/zalava/providers/home-assistant/tools/home_assistant_entities/invoke",
              Map.of("arguments", Map.of("area", "living_room", "query", "light.room")));
      assertThat(lookup.status()).isEqualTo(200);
      var lookupResult = JSON.readTree(lookup.text());
      assertThat(lookupResult.path("success").asBoolean()).isTrue();
      assertThat(lookupResult.path("content").path("entities")).hasSize(1);
      assertThat(lookupResult.path("content").path("entities").get(0).path("entityId").asString())
          .isEqualTo("light.room");

      String missingAreaMarker = "Find the room light in the missing annex";
      stubHomeActionTurn(
          modelServer,
          missingAreaMarker,
          -5,
          homeAssistantToolCall(entityCallback, Map.of("area", "Missing annex", "domain", "light")),
          "I could not find that area. Give me the light's name or entity ID.");
      page.navigate(baseUrl + "/chat");
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
          .click();
      page.locator("#message").fill(missingAreaMarker);
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      page.getByText("I could not find that area. Give me the light's name or entity ID.")
          .waitFor();
      modelServer.verify(
          postRequestedFor(urlEqualTo("/v1/chat/completions"))
              .withRequestBody(containing(missingAreaMarker))
              .withRequestBody(containing("No Home Assistant area matched")));
      assertThat(ha.actionRequests()).hasSize(0);

      String marker = "Home Assistant turn on light.room and light.denied";
      String callback =
          ZalavaToolCallbackNames.forTool("home-assistant", "home_assistant_execute_action");
      String arguments =
          JSON.writeValueAsString(
              JSON.writeValueAsString(
                  Map.of(
                      "domain",
                      "light",
                      "action",
                      "turn_on",
                      "entityId",
                      "light.room",
                      "serviceData",
                      Map.of("effect", "warm"))));
      String deniedArguments =
          JSON.writeValueAsString(
              JSON.writeValueAsString(
                  Map.of("domain", "light", "action", "turn_on", "entityId", "light.denied")));
      String offlineArguments =
          JSON.writeValueAsString(
              JSON.writeValueAsString(
                  Map.of("domain", "light", "action", "turn_on", "entityId", "light.offline")));
      String call =
          """
          data: {"id":"ha","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"ha-action","type":"function","function":{"name":"%s","arguments":%s}},{"index":1,"id":"ha-denied","type":"function","function":{"name":"%s","arguments":%s}},{"index":2,"id":"ha-offline","type":"function","function":{"name":"%s","arguments":%s}}]},"finish_reason":null}]}

          data: {"id":"ha","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

          data: [DONE]

          """
              .formatted(
                  callback, arguments, callback, deniedArguments, callback, offlineArguments);
      modelServer.stubFor(
          WireMock.post(urlEqualTo("/v1/chat/completions"))
              .atPriority(-1)
              .withRequestBody(
                  matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
              .willReturn(
                  aResponse().withHeader("Content-Type", "text/event-stream").withBody(call)));
      modelServer.stubFor(
          WireMock.post(urlEqualTo("/v1/chat/completions"))
              .atPriority(-2)
              .withRequestBody(
                  matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
              .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
              .willReturn(
                  aResponse()
                      .withHeader("Content-Type", "text/event-stream")
                      .withBody(
                          """
          data: {"id":"ha-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"The light action awaits your approval."},"finish_reason":null}]}

          data: {"id":"ha-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

          data: [DONE]

          """)));
      page.navigate(baseUrl + "/chat");
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
          .click();
      page.locator("#message").fill(marker);
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      page.getByText("The light action awaits your approval.").waitFor();
      assertThat(ha.actionRequests()).hasSize(0);
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval"))
          .click();
      var cards =
          page.getByRole(
              AriaRole.REGION, new Page.GetByRoleOptions().setName("Pending permission"));
      PlaywrightAssertions.assertThat(cards).hasCount(3);
      PlaywrightAssertions.assertThat(
              page.locator(".message.assistant").last().locator("[data-trusted-approval='true']"))
          .hasCount(3);
      PlaywrightAssertions.assertThat(page.locator(".inline-approval-group--thread")).hasCount(0);
      var approved = cards.filter(new Locator.FilterOptions().setHasText("light.room"));
      var denied = cards.filter(new Locator.FilterOptions().setHasText("light.denied"));
      var offline = cards.filter(new Locator.FilterOptions().setHasText("light.offline"));
      openDetails(page.locator(".message.assistant").last());
      var tool =
          page.locator("#chat-inspector .answer-tool")
              .filter(new Locator.FilterOptions().setHasText("light.room"));
      String preview = tool.locator("pre").last().textContent();
      String requestId =
          JSON.readTree(preview).path("content").path("approvalRequestId").asString();
      assertThat(requestId).isNotBlank();
      page.getByRole(
              AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Close details").setExact(true))
          .click();
      try (var outsider = browser.newContext()) {
        Page outsiderPage = outsider.newPage();
        signIn(outsiderPage, "released-clock-member", INITIAL_PASSWORD + "-changed", false);
        outsiderPage.navigate(baseUrl + "/chat");
        outsiderPage.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
        String attempt =
            (String)
                outsiderPage.evaluate(
                    """
                    requestId => new Promise((resolve, reject) => {
                      const socket = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/ws/ui/chat`);
                      const timeout = setTimeout(() => { socket.close(); reject(new Error('permission response timed out')); }, 10000);
                      socket.onmessage = event => {
                        const message = JSON.parse(event.data);
                        if (message.type === 'permission.direct') {
                          if (JSON.stringify(message).includes(requestId)) {
                            clearTimeout(timeout); socket.close(); reject(new Error('another user request was exposed')); return;
                          }
                          socket.send(JSON.stringify({protocol:'zalava.ui/v1', type:'permission.decide', requestId, decision:'allow-once'}));
                        }
                        if (message.type === 'failure') {
                          clearTimeout(timeout); socket.close(); resolve(JSON.stringify(message));
                        }
                      };
                      socket.onerror = () => { clearTimeout(timeout); reject(new Error('permission socket failed')); };
                    })
                    """,
                    requestId);
        assertThat(attempt).contains("failure");
      }
      assertThat(ha.actionRequests()).hasSize(0);
      PlaywrightAssertions.assertThat(cards).hasCount(3);
      approved
          .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Allow once"))
          .click();
      page.getByText(
              "Permission allowed once; the provider returned success. External effects were not independently verified.")
          .waitFor();
      assertThat(ha.actionRequests()).hasSize(1);
      assertThat(ha.actionRequests())
          .containsExactly(JSON.valueToTree(Map.of("entity_id", "light.room", "effect", "warm")));
      denied
          .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Deny").setExact(true))
          .click();
      page.getByText("Permission denied; operation was not run.").waitFor();
      assertThat(ha.actionRequests()).hasSize(1);
      offline
          .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Allow once"))
          .click();
      page.getByText(
              "Permission allowed once, but the operation returned an error. Check the result before retrying.")
          .waitFor();
      assertThat(ha.actionRequests()).hasSize(1);
      for (int width : new int[] {1440, 768, 390}) {
        page.setViewportSize(width, 900);
        if (width <= 1024)
          page.waitForFunction(
              "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
        page.getByText(
                "Permission allowed once, but the operation returned an error. Check the result before retrying.")
            .scrollIntoViewIfNeeded();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("home-assistant-unavailable-" + width + ".png")));
      }
      page.setViewportSize(1440, 900);
      var answer = page.locator(".message.assistant").last();
      PlaywrightAssertions.assertThat(answer)
          .containsText(
              "the provider returned success; external effects were not independently verified.");
      PlaywrightAssertions.assertThat(answer).containsText("permission denied or revoked.");
      PlaywrightAssertions.assertThat(answer).containsText("failed after approval.");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Workspace details"))
          .click();
      for (int width : new int[] {1440, 768, 390}) {
        page.setViewportSize(width, 900);
        if (width <= 1024)
          page.waitForFunction(
              "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
        assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
            .isTrue();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("home-assistant-chat-outcome-" + width + ".png")));
      }
      page.setViewportSize(1440, 900);
      page.reload();
      PlaywrightAssertions.assertThat(page.locator(".message.assistant").last())
          .containsText(
              "the provider returned success; external effects were not independently verified.");
      String retainedConversation = activeConversationId(page);
      stop();
      start(postgres, workspace, "dev");
      page.context().clearCookies();
      signIn(page, LOGIN, PASSWORD, false);
      page.navigate(baseUrl + "/chat");
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      selectConversationFromSidebar(page, retainedConversation);
      var restored = page.locator(".message.assistant").last();
      PlaywrightAssertions.assertThat(restored)
          .containsText(
              "the provider returned success; external effects were not independently verified.");
      PlaywrightAssertions.assertThat(restored).containsText("permission denied or revoked.");
      PlaywrightAssertions.assertThat(restored).containsText("failed after approval.");
      openDetails(restored);
      PlaywrightAssertions.assertThat(
              page.locator("#chat-inspector .answer-tool > summary").first())
          .containsText("Unavailable");
      assertThat(ha.actionRequests()).hasSize(1);
      for (int width : new int[] {1440, 768, 390}) {
        page.setViewportSize(width, 900);
        if (width <= 1024)
          page.waitForFunction(
              "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
        assertThat((Boolean) restored.evaluate("e => e.scrollWidth <= e.clientWidth")).isTrue();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(
                    diagnostics.resolve("home-assistant-restored-outcomes-" + width + ".png")));
      }
      page.setViewportSize(1440, 900);
      proveStandingHomeActionHistory(page, browser, modelServer, ha, postgres, workspace);
      proveMemberAutoHomeActionExecution(page, browser, modelServer, ha);
      startModule(page, "zalava-module-time");
      startModule(page, "zalava-module-shopping-list");
    } catch (Throwable failure) {
      Files.writeString(diagnostics.resolve("home-assistant-chat-failure.html"), page.content());
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("home-assistant-chat-failure.png")));
      Files.writeString(
          diagnostics.resolve("home-assistant-chat-model-requests.txt"),
          modelServer.getAllServeEvents().stream()
              .map(event -> event.getRequest().getBodyAsString())
              .toList()
              .toString());
      throw failure;
    }
  }

  private String activeConversationId(Page page) {
    page.waitForFunction(
        "() => (document.querySelector('.conversation-current')?.dataset.activeConversation || '') !== ''");
    return page.locator(".conversation-current").getAttribute("data-active-conversation");
  }

  private void selectConversationFromSidebar(Page page, String id) {
    var toggle = page.locator(".conversation-sidebar-toggle");
    if (!"true".equals(toggle.getAttribute("aria-expanded"))) {
      toggle.click();
    }
    page.locator(".conversation-item[data-conversation-id='" + id + "']").click();
  }

  private void proveStandingHomeActionHistory(
      Page page,
      Browser browser,
      WireMockServer modelServer,
      HomeAssistantDiscoveryFixture ha,
      PostgreSQLContainer postgres,
      Path workspace)
      throws Exception {
    startModule(page, "zalava-module-home-assistant");
    String firstMarker = "Home Assistant grant light.room";
    String repeatMarker = "Home Assistant repeat light.room";
    String unavailableMarker = "Home Assistant unavailable light.room";
    String callback =
        ZalavaToolCallbackNames.forTool("home-assistant", "home_assistant_execute_action");
    String arguments =
        JSON.writeValueAsString(
            JSON.writeValueAsString(
                Map.of(
                    "domain",
                    "light",
                    "action",
                    "turn_on",
                    "entityId",
                    "light.room",
                    "serviceData",
                    Map.of("effect", "warm"))));
    String actionCall =
        """
        data: {"id":"ha-standing","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"standing-action","type":"function","function":{"name":"%s","arguments":%s}}]},"finish_reason":null}]}

        data: {"id":"ha-standing","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

        data: [DONE]

        """
            .formatted(callback, arguments);
    stubHomeActionTurn(
        modelServer, firstMarker, -20, actionCall, "The light action needs approval.");
    stubHomeActionTurn(
        modelServer,
        repeatMarker,
        -22,
        actionCall,
        "Home Assistant accepted the action; its physical outcome is not verified.");
    stubHomeActionTurn(
        modelServer,
        unavailableMarker,
        -26,
        actionCall,
        "The target is unavailable; check its state before retrying.");
    page.navigate(baseUrl + "/chat");
    page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
        .click();
    page.locator("#message").fill(firstMarker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("The light action needs approval.").waitFor();
    String conversation = activeConversationId(page);
    openDetails(page.locator(".message.assistant").last());
    var firstTool = page.locator("#chat-inspector .answer-tool").first();
    String requestId =
        JSON.readTree(firstTool.locator("pre").last().textContent())
            .path("content")
            .path("approvalRequestId")
            .asString();
    assertThat(requestId).isNotBlank();
    page.getByRole(
            AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Close details").setExact(true))
        .click();
    APIResponse grant =
        post(
            page.context(),
            page,
            "/api/zalava/permission-requests/" + requestId + "/allow-tool",
            Map.of());
    assertThat(grant.status()).isEqualTo(200);
    assertThat(JSON.readTree(grant.text()).path("success").booleanValue()).isTrue();
    assertThat(ha.actionRequests()).hasSize(2);
    page.navigate(baseUrl + "/chat");
    page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
    selectConversationFromSidebar(page, conversation);
    page.locator("#message").fill(repeatMarker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("Home Assistant accepted the action; its physical outcome is not verified.")
        .waitFor();
    assertThat(ha.actionRequests()).hasSize(3);
    modelServer.verify(
        postRequestedFor(urlEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(repeatMarker))
            .withRequestBody(containing("physicalOutcomeVerified")));
    var liveAnswer = page.locator(".message.assistant").last();
    openDetails(liveAnswer);
    PlaywrightAssertions.assertThat(page.locator("#chat-inspector .answer-tool > summary"))
        .hasCount(1);
    String staleOptionMarker = "Try the previous Home Assistant scene again";
    stubHomeActionTurn(
        modelServer,
        staleOptionMarker,
        -24,
        actionCall,
        "That effect is no longer available. Choose an updated option.");
    ha.setEffect("cool");
    page.locator("#message").fill(staleOptionMarker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("That effect is no longer available. Choose an updated option.").waitFor();
    modelServer.verify(
        postRequestedFor(urlEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(staleOptionMarker))
            .withRequestBody(containing("must use a listed option value")));
    assertThat(ha.actionRequests()).hasSize(3);
    ha.setEffect("warm");
    ha.setRoomState("unavailable");
    page.locator("#message").fill(unavailableMarker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("The target is unavailable; check its state before retrying.").waitFor();
    assertThat(ha.actionRequests()).hasSize(3);
    modelServer.verify(
        postRequestedFor(urlEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(unavailableMarker))
            .withRequestBody(containing("Target entity is unavailable")));

    stop();
    start(postgres, workspace, "dev");
    page.context().clearCookies();
    signIn(page, LOGIN, PASSWORD, false);
    page.navigate(baseUrl + "/chat");
    page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
    selectConversationFromSidebar(page, conversation);
    var restored =
        page.locator(".message.assistant")
            .filter(
                new Locator.FilterOptions()
                    .setHasText(
                        "Home Assistant accepted the action; its physical outcome is not verified."));
    PlaywrightAssertions.assertThat(restored)
        .containsText(
            "the provider returned success; external effects were not independently verified.");
    openDetails(restored);
    PlaywrightAssertions.assertThat(page.locator("#chat-inspector .answer-tool > summary"))
        .hasCount(1);
    page.locator("#chat-inspector .answer-tool > summary").first().click();
    PlaywrightAssertions.assertThat(page.locator("#chat-inspector"))
        .containsText("Other parameters omitted");
    var uncertain = page.locator(".message.assistant").last();
    PlaywrightAssertions.assertThat(uncertain).containsText("action outcome is unavailable.");
    openDetails(uncertain);
    page.locator("#chat-inspector .answer-tool > summary").first().click();
    PlaywrightAssertions.assertThat(page.locator("#chat-inspector"))
        .containsText("The action outcome could not be verified. Check its state before retrying.");
    assertThat(ha.actionRequests()).hasSize(3);
    try (var outsider = browser.newContext()) {
      Page outsiderPage = outsider.newPage();
      signIn(outsiderPage, "released-clock-member", INITIAL_PASSWORD + "-changed", false);
      assertThat(outsider.request().get(baseUrl + "/chat/" + conversation + "/evidence").status())
          .isEqualTo(404);
    }
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("home-assistant-standing-history-" + width + ".png")));
    }
    page.setViewportSize(1440, 900);
  }

  private void proveMemberAutoHomeActionExecution(
      Page adminPage, Browser browser, WireMockServer modelServer, HomeAssistantDiscoveryFixture ha)
      throws Exception {
    ha.setRoomState("off");
    adminPage.navigate(baseUrl + "/zalava/accounts/permissions");
    adminPage.locator("#permission-subject").selectOption("member");
    var executeRow =
        adminPage.locator("[data-permission-tool='home-assistant:home_assistant_execute_action']");
    executeRow.getByLabel("Tool access for home_assistant_execute_action").selectOption("ALLOW");
    executeRow
        .getByLabel("Chat confirmation for home_assistant_execute_action")
        .selectOption("AUTO");
    adminPage
        .getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save permissions"))
        .click();
    adminPage.getByText("Permissions saved.").waitFor();

    try (var memberContext = browser.newContext()) {
      Page memberPage = memberContext.newPage();
      memberPage.setViewportSize(1440, 900);
      signIn(memberPage, "released-clock-member", INITIAL_PASSWORD + "-changed", false);
      String marker = "Member turn on light.room without confirmation";
      String callback =
          ZalavaToolCallbackNames.forTool("home-assistant", "home_assistant_execute_action");
      String actionCall =
          homeAssistantToolCall(
              callback,
              Map.of(
                  "domain",
                  "light",
                  "action",
                  "turn_on",
                  "entityId",
                  "light.room",
                  "serviceData",
                  Map.of("effect", "warm")));
      stubHomeActionTurn(
          modelServer, marker, -30, actionCall, "Turned on the living room light automatically.");
      int beforeRequests = ha.actionRequests().size();
      memberPage.navigate(baseUrl + "/chat");
      memberPage.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      memberPage.locator("#message").fill(marker);
      memberPage
          .getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      memberPage.getByText("Turned on the living room light automatically.").waitFor();
      assertThat(ha.actionRequests()).hasSize(beforeRequests + 1);
      PlaywrightAssertions.assertThat(
              memberPage.locator("[data-trusted-approval='true'][data-approval-status='pending']"))
          .hasCount(0);
    } finally {
      adminPage.navigate(baseUrl + "/zalava/accounts/permissions");
      adminPage.locator("#permission-subject").selectOption("member");
      var executeRowReset =
          adminPage.locator(
              "[data-permission-tool='home-assistant:home_assistant_execute_action']");
      executeRowReset
          .getByLabel("Tool access for home_assistant_execute_action")
          .selectOption("DENY");
      executeRowReset
          .getByLabel("Chat confirmation for home_assistant_execute_action")
          .selectOption("INHERIT");
      adminPage
          .getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save permissions"))
          .click();
      adminPage.getByText("Permissions saved.").waitFor();
    }
  }

  private static String homeAssistantToolCall(String callback, Map<String, Object> arguments) {
    return """
        data: {"id":"ha-lookup","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"ha-area-lookup","type":"function","function":{"name":"%s","arguments":%s}}]},"finish_reason":null}]}

        data: {"id":"ha-lookup","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

        data: [DONE]

        """
        .formatted(callback, JSON.writeValueAsString(JSON.writeValueAsString(arguments)));
  }

  private void stubHomeActionTurn(
      WireMockServer modelServer, String marker, int priority, String actionCall, String reply) {
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(priority)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .willReturn(
                aResponse().withHeader("Content-Type", "text/event-stream").withBody(actionCall)));
    String completed =
        """
        data: {"id":"ha-standing-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":%s},"finish_reason":null}]}

        data: {"id":"ha-standing-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

        data: [DONE]

        """
            .formatted(JSON.writeValueAsString(reply));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(priority - 1)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
            .willReturn(
                aResponse().withHeader("Content-Type", "text/event-stream").withBody(completed)));
  }

  private static void openDetails(Locator answer) {
    Locator toggle = answer.locator(".answer-details-toggle");
    if (!"true".equals(toggle.getAttribute("aria-expanded"))) {
      toggle.click();
    }
  }

  private void proveDirectShoppingApprovals(Page page, WireMockServer modelServer)
      throws Exception {
    page.setViewportSize(1440, 900);
    String marker = "Released Shopping direct approval check";
    String callback = ZalavaToolCallbackNames.forTool("shopping-list-household", "add_item");
    String calls =
        """
        data: {"id":"shopping","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"shopping-milk","type":"function","function":{"name":"%s","arguments":%s}},{"index":1,"id":"shopping-denied","type":"function","function":{"name":"%s","arguments":%s}}]},"finish_reason":null}]}

        data: {"id":"shopping","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

        data: [DONE]

        """
            .formatted(
                callback,
                JSON.writeValueAsString(
                    JSON.writeValueAsString(Map.of("name", "Released approval milk"))),
                callback,
                JSON.writeValueAsString(
                    JSON.writeValueAsString(Map.of("name", "Released denied bread"))));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(2)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .willReturn(
                aResponse().withHeader("Content-Type", "text/event-stream").withBody(calls)));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(0)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(
                        """
        data: {"id":"shopping-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Shopping operations await permission."},"finish_reason":null}]}

        data: {"id":"shopping-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

        data: [DONE]

        """)));
    page.navigate(baseUrl + "/chat");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
        .click();
    page.locator("#message").fill(marker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText(
            "Shopping operations await permission.", new Page.GetByTextOptions().setExact(true))
        .waitFor();
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval"))
        .waitFor();
    page.reload();
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval"))
        .click();
    var cards =
        page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName("Pending permission"));
    var answer = page.locator(".message.assistant").last();
    openDetails(answer);
    var inspectorTools = page.locator("#chat-inspector .answer-tool > summary");
    PlaywrightAssertions.assertThat(inspectorTools).hasCount(2);
    PlaywrightAssertions.assertThat(inspectorTools.first()).containsText("Awaiting permission");
    inspectorTools.first().click();
    PlaywrightAssertions.assertThat(page.locator("#chat-inspector"))
        .containsText("pending_approval");
    page.getByRole(
            AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Close details").setExact(true))
        .click();
    // Sections with accessible names are exposed as regions by the browser.
    PlaywrightAssertions.assertThat(cards).hasCount(2);
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      assertThat((Boolean) cards.first().evaluate("e => e.scrollWidth<=e.clientWidth")).isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("shopping-direct-pending-" + width + ".png")));
    }
    page.setViewportSize(1440, 900);
    var milk = cards.filter(new Locator.FilterOptions().setHasText("Released approval milk"));
    var bread = cards.filter(new Locator.FilterOptions().setHasText("Released denied bread"));
    milk.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Allow once")).focus();
    page.keyboard().press("Enter");
    page.getByText(
            "Permission allowed once; the provider returned success. External effects were not independently verified.")
        .waitFor();
    PlaywrightAssertions.assertThat(cards).hasCount(1);
    bread
        .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Deny").setExact(true))
        .click();
    page.getByText("Permission denied; operation was not run.").waitFor();
    PlaywrightAssertions.assertThat(cards).hasCount(0);
    PlaywrightAssertions.assertThat(answer.locator(".approval-outcome")).hasCount(2);
    PlaywrightAssertions.assertThat(answer)
        .containsText(
            "the provider returned success; external effects were not independently verified.");
    PlaywrightAssertions.assertThat(answer).containsText("permission denied or revoked.");
    page.reload();
    PlaywrightAssertions.assertThat(
            page.locator(".message.assistant").last().locator(".approval-outcome"))
        .hasCount(2);
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, width == 390 ? 844 : width == 768 ? 1024 : 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("chat-approval-outcome-" + width + ".png")));
    }
    page.setViewportSize(1440, 900);
    var outcomeLink =
        page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("View action 1 details"));
    String evidenceTarget = outcomeLink.getAttribute("href");
    outcomeLink.focus();
    page.keyboard().press("Enter");
    PlaywrightAssertions.assertThat(page.locator(evidenceTarget)).hasAttribute("open", "");
    PlaywrightAssertions.assertThat(page.locator(evidenceTarget).locator("summary"))
        .containsText("Action 1:");
    String followUp = "What happened to the approved and denied actions?";
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(-1)
            .withRequestBody(containing(followUp))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(
                        """
        data: {"id":"approval-followup","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Approval context received."},"finish_reason":null}]}

        data: {"id":"approval-followup","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

        data: [DONE]

        """)));
    page.locator("#message").fill(followUp);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("Approval context received.").waitFor();
    modelServer.verify(
        postRequestedFor(urlEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(followUp))
            .withRequestBody(containing("approved; execution succeeded"))
            .withRequestBody(containing("approval denied"))
            .withRequestBody(containing("originating user request (untrusted)")));
    page.navigate(baseUrl + "/apps/zalava-module-shopping-list/shopping-list");
    PlaywrightAssertions.assertThat(
            page.getByText("Released approval milk", new Page.GetByTextOptions().setExact(true)))
        .hasCount(1);
    assertThat(page.content()).doesNotContain("Released denied bread");
    page.reload();
    PlaywrightAssertions.assertThat(
            page.getByText("Released approval milk", new Page.GetByTextOptions().setExact(true)))
        .hasCount(1);
    page.screenshot(
        new Page.ScreenshotOptions().setPath(diagnostics.resolve("shopping-direct-persisted.png")));
  }

  private void proveChatConfirmationSettings(Page page, Browser browser, WireMockServer modelServer)
      throws Exception {
    page.setViewportSize(1440, 900);
    page.navigate(baseUrl + "/zalava/accounts/chat-confirmations");
    var row = page.locator("[data-confirmation-tool='shopping-list-household:add_item']");
    PlaywrightAssertions.assertThat(row).containsText("Existing policy");
    row.locator("form[action$='/role']")
        .first()
        .locator("select[name=choice]")
        .selectOption("AUTO");
    row.getByRole(
            AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save administrator default"))
        .focus();
    page.keyboard().press("Enter");
    page.getByText("Role confirmation default saved.").waitFor();
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      assertThat((Boolean) row.evaluate("e => e.scrollWidth<=e.clientWidth")).isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("chat-confirmation-role-" + width + ".png"))
              .setFullPage(true));
    }
    page.setViewportSize(1440, 900);
    page.reload();
    assertThat(
            row.locator("form[action$='/role']")
                .first()
                .locator("select[name=choice]")
                .inputValue())
        .isEqualTo("AUTO");
    String account =
        page.locator("#confirmation-account option")
            .filter(new Locator.FilterOptions().setHasText(LOGIN))
            .getAttribute("value");
    page.locator("#confirmation-account").selectOption(account);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Show individual settings"))
        .click();
    PlaywrightAssertions.assertThat(row).containsText("Run without confirmation");
    PlaywrightAssertions.assertThat(row).containsText("Role default");
    row.locator("form[action$='/user'] select[name=choice]").selectOption("REQUIRE");
    row.getByRole(
            AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save individual setting"))
        .click();
    PlaywrightAssertions.assertThat(row).containsText("Require confirmation · User override");
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      assertThat((Boolean) row.evaluate("e => e.scrollWidth<=e.clientWidth")).isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("chat-confirmation-individual-" + width + ".png"))
              .setFullPage(true));
    }
    page.setViewportSize(1440, 900);
    sendShoppingPolicyTurn(
        page, modelServer, "Confirmation-required bread", "Policy guarded bread");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval"))
        .click();
    var card =
        page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName("Pending permission"));
    PlaywrightAssertions.assertThat(card).containsText("Policy guarded bread");
    card.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Deny").setExact(true))
        .click();
    page.getByText("Permission denied; operation was not run.").waitFor();
    page.navigate(baseUrl + "/zalava/accounts/chat-confirmations?accountId=" + account);
    row.locator("form[action$='/user'] select[name=choice]").selectOption("INHERIT");
    row.getByRole(
            AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save individual setting"))
        .click();
    PlaywrightAssertions.assertThat(row).containsText("Run without confirmation · Role default");
    sendShoppingPolicyTurn(page, modelServer, "Confirmation-auto milk", "Policy automatic milk");
    PlaywrightAssertions.assertThat(
            page.getByRole(
                AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval")))
        .hasCount(0);
    page.navigate(baseUrl + "/apps/zalava-module-shopping-list/shopping-list");
    PlaywrightAssertions.assertThat(
            page.getByText("Policy automatic milk", new Page.GetByTextOptions().setExact(true)))
        .hasCount(1);
    assertThat(page.content()).doesNotContain("Policy guarded bread");
    page.reload();
    PlaywrightAssertions.assertThat(
            page.getByText("Policy automatic milk", new Page.GetByTextOptions().setExact(true)))
        .hasCount(1);
    page.navigate(baseUrl + "/zalava/accounts/tool-defaults");
    var access = page.locator("[data-tool-access='shopping-list-household:add_item']");
    access.locator("select[name=membersAllowed]").selectOption("true");
    access
        .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save default"))
        .click();
    page.navigate(baseUrl + "/zalava/accounts/chat-confirmations");
    row.locator("form[action$='/role']").nth(1).locator("select[name=choice]").selectOption("AUTO");
    row.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save member default"))
        .click();
    try (var memberContext = browser.newContext()) {
      Page member = memberContext.newPage();
      signIn(member, "released-clock-member", PASSWORD, false);
      sendShoppingPolicyTurn(
          member, modelServer, "Member confirmation-auto", "Member automatic milk");
      PlaywrightAssertions.assertThat(
              member.getByRole(
                  AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval")))
          .hasCount(0);
      member.navigate(baseUrl + "/apps");
      PlaywrightAssertions.assertThat(
              member.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Shopping List")))
          .hasCount(0);
      assertThat(
              member
                  .request()
                  .get(baseUrl + "/apps/zalava-module-shopping-list/shopping-list")
                  .status())
          .isEqualTo(403);
      page.navigate(baseUrl + "/zalava/accounts/app-access");
      var app = page.locator("[data-app-access='zalava-module-shopping-list:shopping-list']");
      PlaywrightAssertions.assertThat(app).containsText("Not allowed");
      for (int width : new int[] {1440, 768, 390}) {
        page.setViewportSize(width, 900);
        if (width <= 1024)
          page.waitForFunction(
              "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
        assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
            .isTrue();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("app-access-" + width + ".png"))
                .setFullPage(true));
      }
      page.setViewportSize(1440, 900);
      app.locator("select[name=allowed]").selectOption("true");
      app.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save member default"))
          .focus();
      page.keyboard().press("Enter");
      page.getByText("Member default saved.").waitFor();
      page.reload();
      assertThat(app.locator("select[name=allowed]").inputValue()).isEqualTo("true");
      member.navigate(baseUrl + "/apps");
      member.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Shopping List")).click();
      PlaywrightAssertions.assertThat(
              member.getByText("Member automatic milk", new Page.GetByTextOptions().setExact(true)))
          .hasCount(1);
      for (int width : new int[] {1440, 768, 390}) {
        member.setViewportSize(width, 900);
        if (width <= 1024)
          member.waitForFunction(
              "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
        assertThat((Boolean) member.evaluate("document.documentElement.scrollWidth<=innerWidth"))
            .isTrue();
        member.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("member-shopping-" + width + ".png"))
                .setFullPage(true));
      }
      member.setViewportSize(1440, 900);
      // The checkbox submits the form and disappears from the active list after navigation.
      member
          .locator("form:has(input[name=name][value='Member automatic milk']) input[type=checkbox]")
          .click();
      member.getByText("Bought Member automatic milk").waitFor();
      member.navigate(baseUrl + "/apps/zalava-module-shopping-list/shopping-list");
      PlaywrightAssertions.assertThat(
              member.getByText("Member automatic milk", new Page.GetByTextOptions().setExact(true)))
          .hasCount(0);
      page.navigate(baseUrl + "/zalava/accounts/app-access");
      app.locator("select[name=allowed]").selectOption("false");
      app.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save member default"))
          .click();
      assertThat(
              member
                  .request()
                  .get(baseUrl + "/apps/zalava-module-shopping-list/shopping-list")
                  .status())
          .isEqualTo(403);
      String memberId =
          page.locator("#member option")
              .filter(new Locator.FilterOptions().setHasText("released-clock-member"))
              .getAttribute("value");
      page.locator("#member").selectOption(memberId);
      page.getByRole(
              AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Show individual settings"))
          .click();
      for (int width : new int[] {1440, 768, 390}) {
        page.setViewportSize(width, 900);
        if (width <= 1024)
          page.waitForFunction(
              "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
        assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
            .isTrue();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve("app-access-individual-" + width + ".png"))
                .setFullPage(true));
      }
      page.setViewportSize(1440, 900);
      app.locator("select[name=decision]").selectOption("ALLOW");
      app.getByRole(
              AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save individual access"))
          .click();
      page.getByText("Individual access saved.").waitFor();
      assertThat(
              member
                  .request()
                  .get(baseUrl + "/apps/zalava-module-shopping-list/shopping-list")
                  .status())
          .isEqualTo(200);
      app.locator("select[name=decision]").selectOption("DENY");
      app.getByRole(
              AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Save individual access"))
          .click();
      assertThat(
              member
                  .request()
                  .get(baseUrl + "/apps/zalava-module-shopping-list/shopping-list")
                  .status())
          .isEqualTo(403);
    }
  }

  private static Locator confirmationControl(Locator row) {
    return row.getByLabel("Chat confirmation");
  }

  private static void savePermissions(Page page) {
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save permissions"))
        .click();
    PlaywrightAssertions.assertThat(page.getByText("Permissions saved.")).isVisible();
  }

  private void proveUnifiedPermissions(Page page, WireMockServer modelServer) throws Exception {
    page.navigate(baseUrl + "/zalava/accounts/permissions");
    var read = page.locator("[data-permission-tool='shopping-list-household:list_items']");
    PlaywrightAssertions.assertThat(read).containsText("Default: no confirmation");
    PlaywrightAssertions.assertThat(read).containsText("List items");
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      if (width == 768)
        assertThat(
                ((Number)
                        confirmationControl(read)
                            .evaluate("element => element.getBoundingClientRect().width"))
                    .doubleValue())
            .isGreaterThan(250.0);
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("unified-role-" + width + ".png"))
              .setFullPage(true));
    }
    page.setViewportSize(1440, 900);
    String memberId =
        page.locator("#permission-subject option")
            .filter(new Locator.FilterOptions().setHasText("released-clock-member"))
            .getAttribute("value");
    page.locator("#permission-subject").selectOption(memberId);
    PlaywrightAssertions.assertThat(
            page.locator("[data-permission-app='zalava-module-shopping-list:shopping-list']"))
        .containsText("Individual override");
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("unified-person-" + width + ".png"))
              .setFullPage(true));
    }
    var memberApp =
        page.locator("[data-permission-app='zalava-module-shopping-list:shopping-list']");
    memberApp.getByLabel("App access").selectOption("ALLOW");
    confirmationControl(read).selectOption("REQUIRE");
    savePermissions(page);
    PlaywrightAssertions.assertThat(memberApp).containsText("Allowed");
    PlaywrightAssertions.assertThat(read).containsText("Require confirmation · User override");
    page.navigate(baseUrl + "/zalava/accounts");
    page.locator("[data-account-id='" + memberId + "']")
        .getByRole(AriaRole.LINK, new Locator.GetByRoleOptions().setName("View permissions"))
        .click();
    PlaywrightAssertions.assertThat(
            page.getByText("Current access, including permissions inherited from the role."))
        .isVisible();
    assertThat(page.locator("select").count()).isZero();
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("account-permissions-" + width + ".png"))
              .setFullPage(true));
    }
    page.setViewportSize(1440, 900);
    page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Manage permissions"))
        .click();
    memberApp.getByLabel("App access").selectOption("DENY");
    confirmationControl(read).selectOption("INHERIT");
    savePermissions(page);
    page.navigate(baseUrl + "/zalava/accounts/permissions?subject=administrator");
    PlaywrightAssertions.assertThat(read).containsText("List items");
    var memory = page.locator("[data-permission-tool='zalava-internal:proposeMemory']");
    confirmationControl(memory).selectOption("REQUIRE");
    confirmationControl(read).selectOption("REQUIRE");
    savePermissions(page);
    page.reload();
    PlaywrightAssertions.assertThat(confirmationControl(read)).hasValue("REQUIRE");
    PlaywrightAssertions.assertThat(confirmationControl(memory)).hasValue("REQUIRE");
    sendShoppingToolTurn(
        page, modelServer, "Read-only confirmation required", "list_items", Map.of());
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval"))
        .click();
    var card =
        page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName("Pending permission"));
    PlaywrightAssertions.assertThat(card).containsText("List items");
    card.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Allow once")).click();
    page.getByText(
            "Read approved. Ask the same question again in this conversation within five minutes.")
        .waitFor();
    page.locator("#message").fill("Read-only confirmation required");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    PlaywrightAssertions.assertThat(
            page.getByText(
                "Policy tool call completed.", new Page.GetByTextOptions().setExact(true)))
        .hasCount(2);
    PlaywrightAssertions.assertThat(
            page.getByRole(
                AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval")))
        .hasCount(0);
    modelServer.verify(
        WireMock.postRequestedFor(urlEqualTo("/v1/chat/completions"))
            .withRequestBody(containing("Read-only confirmation required"))
            .withRequestBody(containing("Policy automatic milk")));
    page.navigate(baseUrl + "/zalava/accounts/permissions?subject=administrator");
    confirmationControl(read).selectOption("INHERIT");
    confirmationControl(memory).selectOption("INHERIT");
    savePermissions(page);
    sendShoppingToolTurn(page, modelServer, "Read-only default auto", "list_items", Map.of());
    PlaywrightAssertions.assertThat(
            page.getByRole(
                AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval")))
        .hasCount(0);
  }

  private void proveKnowledgeReadConfirmation(Page page, WireMockServer modelServer) {
    String marker = "Knowledge approval test rarecedar";
    String fact = "rarecedar-8392 is the private fixture fact.";
    page.navigate(baseUrl + "/knowledge");
    page.locator("#knowledge-file")
        .setInputFiles(
            new FilePayload(
                "confirmation-note.txt", "text/plain", fact.getBytes(StandardCharsets.UTF_8)));
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Upload").setExact(true))
        .click();
    page.getByText("Source uploaded for processing.").waitFor();
    Locator document =
        page.locator("li.box")
            .filter(new Locator.FilterOptions().setHasText("confirmation-note.txt"));
    for (int attempt = 0; attempt < 100 && !document.innerText().contains("Ready"); attempt++) {
      page.waitForTimeout(300);
      page.reload();
    }
    PlaywrightAssertions.assertThat(document).containsText("Ready");
    page.navigate(baseUrl + "/zalava/accounts/permissions?subject=administrator");
    Locator read = page.locator("[data-permission-tool='zalava-knowledge:knowledge.search']");
    PlaywrightAssertions.assertThat(read).containsText("Governed by document permissions");
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("knowledge-permission-" + width + ".png"))
              .setFullPage(true));
    }
    page.setViewportSize(1440, 900);
    confirmationControl(read).selectOption("REQUIRE");
    savePermissions(page);
    String call =
        """
        data: {"id":"knowledge","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"knowledge-call","type":"function","function":{"name":"zalava_knowledge_search_f2405c6159c995e8","arguments":%s}}]},"finish_reason":null}]}

        data: {"id":"knowledge","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

        data: [DONE]

        """
            .formatted(
                JSON.writeValueAsString(
                    JSON.writeValueAsString(Map.of("query", "rarecedar", "limit", 2))));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(2)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .willReturn(
                aResponse().withHeader("Content-Type", "text/event-stream").withBody(call)));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(0)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(
                        """
        data: {"id":"knowledge-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Knowledge tool call completed."},"finish_reason":null}]}

        data: {"id":"knowledge-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

        data: [DONE]

        """)));
    page.navigate(baseUrl + "/chat");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
        .click();
    page.locator("#message").fill(marker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("Knowledge tool call completed.").waitFor();
    assertThat(
            modelServer.getAllServeEvents().stream()
                .map(event -> event.getRequest().getBodyAsString())
                .filter(body -> body.contains(marker)))
        .allMatch(body -> !body.contains("rarecedar-8392"));
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval"))
        .click();
    var card =
        page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName("Pending permission"));
    PlaywrightAssertions.assertThat(card).containsText("Knowledge search");
    card.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Allow once")).click();
    page.getByText(
            "Read approved. Ask the same question again in this conversation within five minutes.")
        .waitFor();
    page.locator("#message").fill(marker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    PlaywrightAssertions.assertThat(page.getByText("Knowledge tool call completed.")).hasCount(2);
    modelServer.verify(
        WireMock.postRequestedFor(urlEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(marker))
            .withRequestBody(containing("rarecedar-8392")));
  }

  private void proveHostCallbackConfirmation(Page page, WireMockServer modelServer) {
    String marker = "Host callback approval scenario";
    String fact = "I prefer apricot orchards for acceptance tests.";
    page.navigate(baseUrl + "/zalava/accounts/permissions?subject=administrator");
    var row = page.locator("[data-permission-tool='zalava-internal:proposeMemory']");
    PlaywrightAssertions.assertThat(row).containsText("Propose Memory");
    PlaywrightAssertions.assertThat(row).containsText("Run without confirmation by default");
    page.locator("#permission-filter").fill("propose memory");
    PlaywrightAssertions.assertThat(row).isVisible();
    PlaywrightAssertions.assertThat(
            page.locator("[data-permission-tool='zalava-internal:beginModuleDevelopment']"))
        .isHidden();
    PlaywrightAssertions.assertThat(page.locator("[data-permission-filter-status]"))
        .containsText("1 matching");
    page.locator("#permission-filter").fill("no such permission");
    PlaywrightAssertions.assertThat(page.locator("[data-permission-filter-status]"))
        .containsText("0 matching");
    page.locator("#permission-filter").fill("");
    PlaywrightAssertions.assertThat(row).isVisible();
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("host-callback-" + width + ".png"))
              .setFullPage(true));
    }
    page.setViewportSize(1440, 900);
    confirmationControl(row).selectOption("REQUIRE");
    savePermissions(page);
    Map<String, Object> proposal = Map.of("scope", "USER", "text", fact, "metadata", Map.of());
    String call =
        """
        data: {"id":"host","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"host-call","type":"function","function":{"name":"proposeMemory","arguments":%s}}]},"finish_reason":null}]}

        data: {"id":"host","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

        data: [DONE]

        """
            .formatted(
                JSON.writeValueAsString(JSON.writeValueAsString(Map.of("proposal", proposal))));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(2)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .willReturn(
                aResponse().withHeader("Content-Type", "text/event-stream").withBody(call)));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(0)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(
                        """
        data: {"id":"host-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Host callback completed."},"finish_reason":null}]}

        data: {"id":"host-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

        data: [DONE]

        """)));
    page.navigate(baseUrl + "/chat");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
        .click();
    page.locator("#message").fill(marker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("Host callback completed.").waitFor();
    assertThat(page.context().request().get(baseUrl + "/memory").text()).doesNotContain(fact);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval"))
        .click();
    var card =
        page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName("Pending permission"));
    PlaywrightAssertions.assertThat(card).containsText("Propose memory");
    card.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Allow once")).click();
    page.getByText(
            "Action approved. Ask the same question again in this conversation within five minutes.")
        .waitFor();
    page.locator("#message").fill(marker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    PlaywrightAssertions.assertThat(page.getByText("Host callback completed.")).hasCount(2);
    assertThat(page.context().request().get(baseUrl + "/memory").text()).contains(fact);

    String deniedMarker = "Host callback denial scenario";
    String deniedFact = "I prefer denied plum orchards for acceptance tests.";
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(2)
            .withRequestBody(
                matchingJsonPath(
                    "$.messages[?(@.role == 'user')].content", containing(deniedMarker)))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(call.replace(fact, deniedFact))));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(0)
            .withRequestBody(
                matchingJsonPath(
                    "$.messages[?(@.role == 'user')].content", containing(deniedMarker)))
            .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(
                        """
        data: {"id":"denied-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Denied callback completed."},"finish_reason":null}]}

        data: {"id":"denied-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

        data: [DONE]

        """)));
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
        .click();
    page.locator("#message").fill(deniedMarker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("Denied callback completed.").waitFor();
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval"))
        .click();
    var deniedCard =
        page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName("Pending permission"));
    PlaywrightAssertions.assertThat(deniedCard).containsText("Propose memory");
    deniedCard.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Deny")).click();
    page.getByText("Permission denied; operation was not run.").waitFor();
    assertThat(page.context().request().get(baseUrl + "/memory").text()).doesNotContain(deniedFact);
  }

  private void proveSkillConfirmation(Page page, WireMockServer modelServer) {
    String marker = "Skill approval fixture question";
    String secretBody = "confidential-skill-body-672";
    String secretDescription = "confidential-description-451";
    page.navigate(baseUrl + "/zalava/accounts/permissions?subject=administrator");
    var skill = page.locator("[data-permission-tool='zalava-internal:Skill']");
    PlaywrightAssertions.assertThat(skill).containsText("automatic skill context");
    for (int width : new int[] {1440, 768, 390}) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            "getComputedStyle(document.querySelector('.zalava-navbar .navbar-menu')).visibility==='hidden' && document.querySelector('.zalava-navbar .navbar-menu').getBoundingClientRect().right<=0");
      assertThat((Boolean) page.evaluate("document.documentElement.scrollWidth<=innerWidth"))
          .isTrue();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("skill-permission-" + width + ".png"))
              .setFullPage(true));
    }
    page.setViewportSize(1440, 900);
    confirmationControl(skill).selectOption("REQUIRE");
    savePermissions(page);
    assertThat(
            post(
                    page.context(),
                    page,
                    "/api/skills/qa-private-skill/activate",
                    Map.of("version", "1.0.0"))
                .status())
        .isEqualTo(200);
    String call =
        """
        data: {"id":"skill","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"skill-call","type":"function","function":{"name":"Skill","arguments":%s}}]},"finish_reason":null}]}

        data: {"id":"skill","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

        data: [DONE]

        """
            .formatted(
                JSON.writeValueAsString(
                    JSON.writeValueAsString(Map.of("command", "qa-private-skill"))));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(2)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .willReturn(
                aResponse().withHeader("Content-Type", "text/event-stream").withBody(call)));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(0)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(
                        """
        data: {"id":"skill-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Skill callback completed."},"finish_reason":null}]}

        data: {"id":"skill-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

        data: [DONE]

        """)));
    page.navigate(baseUrl + "/chat");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
        .click();
    page.locator("#message").fill(marker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("Skill callback completed.").waitFor();
    assertThat(
            modelServer.getAllServeEvents().stream()
                .map(event -> event.getRequest().getBodyAsString())
                .filter(body -> body.contains(marker)))
        .allMatch(body -> !body.contains(secretBody) && !body.contains(secretDescription));
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Jump to approval"))
        .click();
    var card =
        page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName("Pending permission"));
    PlaywrightAssertions.assertThat(card).containsText("Skill");
    card.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Allow once")).click();
    page.getByText(
            "Action approved. Ask the same question again in this conversation within five minutes.")
        .waitFor();
    page.locator("#message").fill(marker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    PlaywrightAssertions.assertThat(page.getByText("Skill callback completed.")).hasCount(2);
    modelServer.verify(
        WireMock.postRequestedFor(urlEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(marker))
            .withRequestBody(containing(secretBody)));
  }

  private void sendShoppingPolicyTurn(
      Page page, WireMockServer modelServer, String marker, String item) {
    sendShoppingToolTurn(page, modelServer, marker, "add_item", Map.of("name", item));
  }

  private void sendShoppingToolTurn(
      Page page,
      WireMockServer modelServer,
      String marker,
      String tool,
      Map<String, Object> arguments) {
    String callback = ZalavaToolCallbackNames.forTool("shopping-list-household", tool);
    String call =
        """
        data: {"id":"policy","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"policy-call","type":"function","function":{"name":"%s","arguments":%s}}]},"finish_reason":null}]}

        data: {"id":"policy","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

        data: [DONE]

        """
            .formatted(callback, JSON.writeValueAsString(JSON.writeValueAsString(arguments)));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(2)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .willReturn(
                aResponse().withHeader("Content-Type", "text/event-stream").withBody(call)));
    modelServer.stubFor(
        WireMock.post(urlEqualTo("/v1/chat/completions"))
            .atPriority(0)
            .withRequestBody(
                matchingJsonPath("$.messages[?(@.role == 'user')].content", containing(marker)))
            .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "text/event-stream")
                    .withBody(
                        """
        data: {"id":"policy-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{"role":"assistant","content":"Policy tool call completed."},"finish_reason":null}]}

        data: {"id":"policy-result","object":"chat.completion.chunk","created":1,"model":"fixture-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

        data: [DONE]

        """)));
    page.navigate(baseUrl + "/chat");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
        .click();
    page.locator("#message").fill(marker);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    page.getByText("Policy tool call completed.", new Page.GetByTextOptions().setExact(true))
        .waitFor();
  }

  private void start(PostgreSQLContainer postgres, Path workspace, String profile)
      throws Exception {
    start(postgres, workspace, profile, false);
  }

  private void start(
      PostgreSQLContainer postgres, Path workspace, String profile, boolean jobsEnabled)
      throws Exception {
    AcceptanceTiming.measure(
        diagnostics,
        "host-startup",
        () -> {
          startMeasured(postgres, workspace, profile, jobsEnabled);
          return null;
        });
  }

  private void startMeasured(
      PostgreSQLContainer postgres, Path workspace, String profile, boolean jobsEnabled)
      throws Exception {
    Path jar =
        Path.of(System.getProperty("zalava.test.boot-jar", "unused-oci.jar")).toAbsolutePath();
    if (ociImage == null) assertThat(jar).exists();
    for (int attempt = 1; attempt <= 3; attempt++) {
      int port;
      try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
        port = socket.getLocalPort();
      }
      baseUrl = "http://127.0.0.1:" + port;
      Path log = diagnostics.resolve("host-" + ++generation + "-" + profile + ".log");
      process =
          hostProcessBuilder(
                  Path.of(System.getProperty("java.home"), "bin/java").toString(),
                  "-Xmx768m",
                  "-Dhttps.proxyHost=127.0.0.1",
                  "-Dhttps.proxyPort=" + (catalogProxy == null ? 0 : catalogProxy.port()),
                  "-Djavax.net.ssl.trustStore="
                      + (catalogProxy == null ? "" : catalogProxy.trustStore()),
                  "-Djavax.net.ssl.trustStorePassword=fixture",
                  "-Dzalava.module.shopping-list.sqlite.path="
                      + workspace.resolve("shopping-list.sqlite"),
                  "-jar",
                  jar.toString(),
                  "--spring.profiles.active=" + profile,
                  "--server.address=127.0.0.1",
                  "--server.port=" + port,
                  "--management.server.port=0",
                  "--spring.datasource.url=" + postgres.getJdbcUrl(),
                  "--spring.datasource.username=" + postgres.getUsername(),
                  "--spring.datasource.password=" + postgres.getPassword(),
                  "--agent.workspace=" + workspace.toUri(),
                  "--zalava.module-configuration.root=" + workspace.resolve("configuration"),
                  "--zalava.accounts.security-enabled=true",
                  "--zalava.accounts.bootstrap-login=" + LOGIN,
                  "--zalava.accounts.bootstrap-password=" + INITIAL_PASSWORD,
                  "--agent.onboarding.completed=true",
                  "--spring.ai.model.chat=unknown",
                  "--agent.channels.telegram.token=false",
                  "--agent.channels.telegram.username=false",
                  "--jobrunr.background-job-server.enabled=" + jobsEnabled,
                  "--jobrunr.dashboard.enabled=false")
              .directory(workspace.toFile())
              .redirectErrorStream(true)
              .redirectOutput(log.toFile())
              .start();
      long deadline = System.nanoTime() + Duration.ofSeconds(120).toNanos();
      while (System.nanoTime() < deadline) {
        String startupLog = Files.readString(log);
        if (!process.isAlive()) {
          if (attempt < 3 && isPortCollision(startupLog, port)) {
            if (ociComposeFleet != null) {
              ociComposeFleet.stop();
              ociComposeFleet = null;
            }
            ociContainer = null;
            process = null;
            break;
          }
          throw new AssertionError("Packaged host exited during startup; diagnostics: " + log);
        }
        OptionalInt startedPort = startedApplicationPort(startupLog);
        if (startedPort.isEmpty() || startedPort.getAsInt() != port) {
          Thread.sleep(250);
          continue;
        }
        try {
          if (http.send(
                      HttpRequest.newBuilder(URI.create(baseUrl + "/login"))
                          .timeout(Duration.ofSeconds(2))
                          .GET()
                          .build(),
                      HttpResponse.BodyHandlers.discarding())
                  .statusCode()
              == 200) {
            assertThat(process.isAlive()).as("packaged host remains running: %s", log).isTrue();
            if (ociImage != null) {
              assertThat(Files.readString(log))
                  .as("usable AOT cache in image; diagnostics: %s", log)
                  .doesNotContain(
                      "Unable to map shared spaces",
                      "An error has occurred while processing the AOT cache",
                      "size has changed");
            }
            return;
          }
        } catch (IOException ignored) {
          // The packaged server has not bound its random loopback port yet.
        }
        Thread.sleep(250);
      }
      if (process != null && process.isAlive()) {
        throw new AssertionError("Packaged host startup timed out; diagnostics: " + log);
      }
    }
    throw new AssertionError("Unable to allocate a free packaged-host port after three attempts");
  }

  static OptionalInt startedApplicationPort(String startupLog) {
    if (!startupLog.contains("Started ZalavaApplication in ")) return OptionalInt.empty();
    var match = STARTED_HTTP_PORT.matcher(startupLog);
    return match.find() ? OptionalInt.of(Integer.parseInt(match.group(1))) : OptionalInt.empty();
  }

  static boolean isPortCollision(String startupLog, int port) {
    return startupLog.contains("Port " + port + " was already in use.");
  }

  private String fixtureUser() {
    try {
      return Files.getAttribute(diagnostics, "unix:uid")
          + ":"
          + Files.getAttribute(diagnostics, "unix:gid");
    } catch (IOException failure) {
      throw new IllegalStateException(
          "OCI acceptance requires Linux bind-mount ownership", failure);
    }
  }

  private void stop() throws Exception {
    AcceptanceTiming.measure(
        diagnostics,
        "host-shutdown",
        () -> {
          stopMeasured();
          return null;
        });
  }

  private void stopMeasured() throws Exception {
    if (process != null) {
      if (ociComposeFleet != null) {
        ociComposeFleet.stop();
        ociComposeFleet = null;
      }
      if (ociContainer != null) {
        Process stopping =
            new ProcessBuilder("docker", "stop", "--time", "20", ociContainer)
                .redirectErrorStream(true)
                .redirectOutput(diagnostics.resolve("docker-stop-" + generation + ".log").toFile())
                .start();
        assertThat(stopping.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(stopping.exitValue()).isZero();
        ociContainer = null;
      }
      process.destroy();
      if (!process.waitFor(20, TimeUnit.SECONDS)) {
        process.destroyForcibly();
        assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
      }
      process = null;
    }
  }

  private void signIn(Page page, String login, String password, boolean temporary) {
    page.navigate(baseUrl + "/login");
    page.locator("input[name=username]").fill(login);
    page.locator("input[name=password]").fill(password);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
    if (temporary) {
      page.locator("input[name=currentPassword]").waitFor();
      page.locator("input[name=currentPassword]").fill(password);
      page.locator("input[name=replacementPassword]").fill(password + "-changed");
      page.locator("input[name=passwordConfirmation]").fill(password + "-changed");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Change password"))
          .click();
    }
    page.waitForURL(url -> !url.endsWith("/login") && !url.endsWith("/account/password"));
  }

  private void installFromCatalog(Page page, BrowserContext admin, Release release)
      throws Exception {
    catalogProxy.invalidMetadata();
    page.navigate(baseUrl + "/modules");
    page.locator("[data-action=refresh-catalog]").click();
    page.locator("article.modules-message[role=alert]").waitFor();
    assertThat(page.locator("[data-installation-request]").count()).isZero();
    catalogProxy.restoreMetadata();
    page.navigate(baseUrl + "/modules");
    page.locator("[data-action=refresh-catalog]").click();
    assertThat(page.locator("main").textContent()).contains("Catalog refreshed: 1 module(s)");
    page.navigate(baseUrl + "/modules/" + release.moduleId());
    page.locator("[data-release-version]").selectOption(release.version());
    catalogProxy.corruptArtifact();
    page.locator("[data-action=request-installation]").click();
    page.locator("article.modules-message[role=alert]").waitFor();
    page.navigate(baseUrl + "/modules");
    assertThat(page.locator("[data-installation-request]").count()).isZero();
    catalogProxy.artifact(release.path());
    prepareCatalogRelease(page, release);
    page.locator("[data-installation-request] [data-action=deny]").click();
    page.navigate(baseUrl + "/monitoring#module-installations");
    assertThat(page.locator("[data-installation-history]").textContent())
        .containsIgnoringCase("denied");
    prepareCatalogRelease(page, release);
    page.locator("[data-installation-request] [data-action=allow]").click();
    page.navigate(baseUrl + "/monitoring#module-installations");
    page.locator("[data-installation-history]")
        .filter(new Locator.FilterOptions().setHasText("SUCCEEDED"))
        .waitFor();
    page.screenshot(
        new Page.ScreenshotOptions().setPath(diagnostics.resolve("catalog-installation.png")));
  }

  private void prepareCatalogRelease(Page page, Release release) {
    page.navigate(baseUrl + "/zalava/control");
    waitForControlSwap(
        page,
        "/catalog/refresh",
        () ->
            page.locator("#module-release-installations button[hx-post$='/catalog/refresh']")
                .click());
    if (!page.locator("#release-module-id").inputValue().equals(release.moduleId())) {
      waitForControlSwap(
          page,
          "/catalog/select",
          () -> page.locator("#release-module-id").selectOption(release.moduleId()));
    }
    page.locator("#release-version").selectOption(release.version());
    page.locator("#module-release-installations button[type=submit]").click();
    page.locator("#module-release-installations button[hx-post$='/allow']").waitFor();
    page.navigate(baseUrl + "/modules");
    page.locator("[data-installation-request] [data-action=allow]").waitFor();
  }

  private void waitForControlSwap(Page page, String path, Runnable action) {
    page.evaluate(
        """
        () => {
          delete document.documentElement.dataset.controlSettled;
          document.addEventListener('htmx:afterSettle', () => {
            document.documentElement.dataset.controlSettled = 'true';
          }, {once: true});
        }
        """);
    var response = page.waitForResponse(candidate -> candidate.url().endsWith(path), action);
    assertThat(response.status()).isEqualTo(200);
    response.finished();
    page.waitForFunction("() => document.documentElement.dataset.controlSettled === 'true'");
  }

  private void startModule(Page page, String moduleId) {
    page.navigate(baseUrl + "/modules/" + moduleId);
    var start = page.locator("form[action='/modules/" + moduleId + "/start'] button");
    if (start.count() > 0) start.click();
  }

  private APIResponse invoke(
      BrowserContext context,
      Page page,
      String provider,
      String tool,
      Map<String, Object> arguments) {
    return post(
        context,
        page,
        "/api/zalava/providers/" + provider + "/tools/" + tool + "/invoke",
        Map.of("actorId", LOGIN, "confirmed", false, "arguments", arguments));
  }

  private APIResponse post(
      BrowserContext context, Page page, String path, Map<String, Object> body) {
    page.navigate(baseUrl + "/modules");
    String csrf =
        context.cookies(baseUrl).stream()
            .filter(cookie -> cookie.name.equals("XSRF-TOKEN"))
            .findFirst()
            .orElseThrow()
            .value;
    return context
        .request()
        .post(
            baseUrl + path, RequestOptions.create().setHeader("X-XSRF-TOKEN", csrf).setData(body));
  }

  private record Release(String moduleId, String version, Path path) {}
}
