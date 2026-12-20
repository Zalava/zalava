package org.zalava.assistant.voice.household.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.zalava.api.InvocationContext;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaOperationResult;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.assistant.voice.household.adapter.out.runtime.RuntimeHouseholdOperations;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator;
import org.zalava.assistant.voice.household.domain.HouseholdCredential;
import org.zalava.assistant.voice.household.domain.HouseholdScope;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Exact;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Field;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ObjectFields;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Rule;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Status;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ToolGrant;
import org.zalava.modules.runtime.LoadedZalavaProvider;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;
import org.zalava.support.ZalavaComponentTest;

@ZalavaComponentTest
class JdbcHouseholdRoomStoreComponentTest {
  @Autowired private DataSource dataSource;
  @Autowired private JdbcHouseholdRoomStore store;
  private HouseholdCredential.Issued issued;
  private HouseholdScope scope;

  @BeforeEach
  void setUp() {
    issued = HouseholdCredential.issue(new SecureRandom());
    scope =
        new HouseholdScope(
            "room-" + UUID.randomUUID(),
            1,
            Status.ACTIVE,
            List.of(
                new Rule(
                    "enciende la luz",
                    "provider",
                    UUID.randomUUID(),
                    "toggle",
                    new ObjectFields(Map.of("target", new Field(true, new Exact("light.room")))))));
    store.create(scope, issued.verifier());
  }

  @Test
  void persistsPolicyAndHashAndRevisionControlsAuthentication() throws Exception {
    try (var connection = dataSource.getConnection();
        var statement =
            connection.prepareStatement(
                "select credential_digest, policy from zalava_voice_household_room where room_id = ?")) {
      statement.setString(1, scope.roomId());
      try (var row = statement.executeQuery()) {
        assertThat(row.next()).isTrue();
        assertThat(row.getString("credential_digest")).hasSize(64).doesNotContain(issued.token());
        assertThat(row.getString("policy")).doesNotContain(issued.token());
      }
    }
    var freshInstance = new JdbcHouseholdRoomStore(dataSource);
    var auth = new HouseholdAuthenticator(freshInstance.credentials());
    var principal = auth.authenticate(scope.roomId(), issued.token()).orElseThrow();
    assertThat(principal.revision()).isEqualTo(1);
    try (var lease = freshInstance.scopes().acquire(scope.roomId()).orElseThrow()) {
      assertThat(lease.value()).isEqualTo(scope);
    }
    var rotated = HouseholdCredential.issue(new SecureRandom());
    var next = new HouseholdScope(scope.roomId(), 2, Status.ACTIVE, scope.rules());
    assertThat(freshInstance.replace(1, next, rotated.verifier())).isTrue();
    assertThat(freshInstance.replace(1, next, rotated.verifier())).isFalse();
    assertThat(auth.authenticate(scope.roomId(), issued.token())).isEmpty();
    assertThat(auth.authenticate(scope.roomId(), rotated.token()).orElseThrow().revision())
        .isEqualTo(2);
  }

  @Test
  void oldPrincipalCannotDispatchAfterCredentialRotation() {
    var auth = new HouseholdAuthenticator(store.credentials());
    var oldPrincipal = auth.authenticate(scope.roomId(), issued.token()).orElseThrow();
    var rotated = HouseholdCredential.issue(new SecureRandom());
    var next = new HouseholdScope(scope.roomId(), 2, Status.ACTIVE, scope.rules());
    assertThat(store.replace(1, next, rotated.verifier())).isTrue();
    var calls = new AtomicInteger();
    var provider = mock(ZalavaProvider.class);
    when(provider.listTools())
        .thenReturn(List.of(new ZalavaToolDescriptor("toggle", "fixture", true)));
    when(provider.descriptor())
        .thenReturn(
            new ProviderDescriptor(
                "provider",
                "fixture",
                "fixture",
                "Fixture",
                "Fixture",
                "1.0",
                ProviderCapabilities.toolsOnly(),
                List.of(),
                Map.of()));
    when(provider.callTool(eq("toggle"), eq(Map.of("target", "light.room")), any()))
        .thenAnswer(
            call -> {
              InvocationContext context = call.getArgument(2);
              assertThat(context.actorId()).isEqualTo("room:" + scope.roomId());
              assertThat(context.confirmed()).isFalse();
              assertThat(context.attributes())
                  .containsExactlyEntriesOf(Map.of("roomRevision", "2"));
              calls.incrementAndGet();
              return ZalavaOperationResult.success(Map.of("secret", "private provider output"));
            });
    var runtime =
        new RuntimeQueries() {
          public List<ZalavaModule> modules() {
            return List.of();
          }

          public List<LoadedZalavaProvider> loadedProviders() {
            return List.of();
          }

          public <T> Optional<T> withBoundProvider(
              String id, BiFunction<UUID, ZalavaProvider, T> callback) {
            assertThat(id).isEqualTo("provider");
            return Optional.of(callback.apply(scope.rules().getFirst().generation(), provider));
          }
        };
    var executor =
        new HouseholdActionExecutor(store.scopes(), new RuntimeHouseholdOperations(runtime));
    var request =
        new HouseholdActionExecutor.Request(
            oldPrincipal, "provider", "toggle", Map.of("target", "light.room"));
    assertThat(executor.execute(request)).isEqualTo(HouseholdActionExecutor.Outcome.DENIED);
    assertThat(calls).hasValue(0);
    var current = auth.authenticate(scope.roomId(), rotated.token()).orElseThrow();
    assertThat(
            executor.execute(
                new HouseholdActionExecutor.Request(
                    current, "provider", "toggle", Map.of("target", "light.room"))))
        .isEqualTo(HouseholdActionExecutor.Outcome.EXECUTED);
    assertThat(calls).hasValue(1);
  }

  @Test
  void revocationWaitsForAnActiveScopeLeaseAndAppliesAfterRelease() throws Exception {
    var started = new CountDownLatch(1);
    var pool = Executors.newSingleThreadExecutor();
    try (var lease = store.scopes().acquire(scope.roomId()).orElseThrow()) {
      var revoked = new HouseholdScope(scope.roomId(), 2, Status.REVOKED, scope.rules());
      var future =
          pool.submit(
              () -> {
                started.countDown();
                return store.replace(1, revoked, issued.verifier());
              });
      assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
      assertThatExceptionOfType(TimeoutException.class)
          .isThrownBy(() -> future.get(200, TimeUnit.MILLISECONDS));
      lease.close();
      assertThat(future.get(5, TimeUnit.SECONDS)).isTrue();
      assertThat(
              new HouseholdAuthenticator(store.credentials())
                  .authenticate(scope.roomId(), issued.token()))
          .isEmpty();
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void persistsConversationAndToolGrantsAndEnforcesHomeActionPolicyOnInvokeTool() {
    UUID binding = UUID.randomUUID();
    var readGrant = new ToolGrant("items-provider", binding, "list_items", false);
    var actionGrant =
        new ToolGrant("home-assistant", binding, "home_assistant_execute_action", true);
    var cred = HouseholdCredential.issue(new SecureRandom());
    var convScope =
        new HouseholdScope(
            "conv-room-" + UUID.randomUUID(),
            1,
            Status.ACTIVE,
            List.of(),
            true,
            List.of(readGrant, actionGrant));
    store.create(convScope, cred.verifier());

    var fresh = new JdbcHouseholdRoomStore(dataSource);
    try (var lease = fresh.scopes().acquire(convScope.roomId()).orElseThrow()) {
      assertThat(lease.value()).isEqualTo(convScope);
    }

    var provider = mock(ZalavaProvider.class);
    when(provider.listTools())
        .thenReturn(
            List.of(
                new ZalavaToolDescriptor("list_items", "List", false),
                new ZalavaToolDescriptor("home_assistant_execute_action", "Execute", true)));
    when(provider.descriptor())
        .thenReturn(
            new ProviderDescriptor(
                "home-assistant",
                "zalava-module-home-assistant",
                "home-automation",
                "Home Assistant",
                "HA",
                "1.0",
                ProviderCapabilities.toolsOnly(),
                List.of("home"),
                Map.of("instance", "default")));
    when(provider.capabilities()).thenReturn(ProviderCapabilities.toolsOnly());
    when(provider.callTool(eq("home_assistant_execute_action"), any(), any()))
        .thenAnswer(
            call -> {
              InvocationContext context = call.getArgument(2);
              assertThat(context.actorId()).isEqualTo("room:" + convScope.roomId());
              assertThat(context.confirmed()).isFalse();
              return ZalavaOperationResult.success(Map.of("ok", true));
            });

    var runtime =
        new RuntimeQueries() {
          public List<ZalavaModule> modules() {
            return List.of();
          }

          public List<LoadedZalavaProvider> loadedProviders() {
            return List.of();
          }

          public <T> Optional<T> withBoundProvider(
              String id, BiFunction<UUID, ZalavaProvider, T> callback) {
            return Optional.of(callback.apply(binding, provider));
          }
        };

    var auth = new HouseholdAuthenticator(fresh.credentials());
    var principal = auth.authenticate(convScope.roomId(), cred.token()).orElseThrow();
    var executor =
        new HouseholdActionExecutor(fresh.scopes(), new RuntimeHouseholdOperations(runtime));

    // Sensitive lock domain is denied even when tool grant is present.
    assertThat(
            executor.executeTool(
                new HouseholdActionExecutor.Request(
                    principal,
                    "home-assistant",
                    "home_assistant_execute_action",
                    Map.of("domain", "lock", "action", "unlock", "entityId", "lock.front"))))
        .isEqualTo(HouseholdActionExecutor.ToolExecution.denied());

    // Allowed light batch executes with room actor and confirmed=false.
    assertThat(
            executor
                .executeTool(
                    new HouseholdActionExecutor.Request(
                        principal,
                        "home-assistant",
                        "home_assistant_execute_action",
                        Map.of(
                            "domain",
                            "light",
                            "action",
                            "turn_on",
                            "entityIds",
                            List.of("light.living_one", "light.living_two"))))
                .outcome())
        .isEqualTo(HouseholdActionExecutor.Outcome.EXECUTED);
  }
}
