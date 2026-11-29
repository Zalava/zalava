package org.zalava.capabilities.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zalava.api.InvocationContext;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.capabilities.approval.adapter.out.filesystem.FileSystemApprovalRequestStore;
import org.zalava.identity.channels.application.InvocationChannelContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class ZalavaToolApprovalRequestsTest {

  @TempDir Path workspace;
  private ZalavaToolApprovalRequests requests;
  private static final ObjectMapper JSON = new ObjectMapper();

  @BeforeEach
  void setUp() {
    var store = new FileSystemApprovalRequestStore(workspace);
    requests = new ZalavaToolApprovalRequests(store);
  }

  @Test
  void generationIsHostSuppliedPersistedAndPartOfPendingRequestIdentity() throws Exception {
    var provider = provider("fixture-module");
    var tool = new ZalavaToolDescriptor("write", "Write", true);
    var context =
        new InvocationContext(
            "actor", false, Map.of("providerGeneration", UUID.randomUUID().toString()));
    var arguments = JSON.createObjectNode().put("target", "one");
    var generation = UUID.randomUUID();
    var entry =
        requests.create(
            provider,
            tool,
            context,
            arguments,
            null,
            ZalavaToolApprovalRequests.PolicyBinding.EXACT_INVOCATION,
            generation);
    assertThat(
            requests
                .create(
                    provider,
                    tool,
                    context,
                    arguments,
                    null,
                    ZalavaToolApprovalRequests.PolicyBinding.EXACT_INVOCATION,
                    generation)
                .requestId())
        .isEqualTo(entry.requestId());
    assertThat(
            requests
                .create(
                    provider,
                    tool,
                    context,
                    arguments,
                    null,
                    ZalavaToolApprovalRequests.PolicyBinding.EXACT_INVOCATION,
                    UUID.randomUUID())
                .requestId())
        .isNotEqualTo(entry.requestId());
    requests.allowUnscopedTool(entry.requestId());
    requests.recordExecutionOutcome(entry.requestId(), true);
    var reopened = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    assertThat(reopened.get(entry.requestId()).providerGeneration()).isEqualTo(generation);
    reopened.revokeToolPolicy(entry.requestId());
    assertThat(reopened.get(entry.requestId()).providerGeneration()).isEqualTo(generation);

    Path file = workspace.resolve("approval-requests").resolve(entry.requestId() + ".json");
    ObjectNode legacy = (ObjectNode) JSON.readTree(file.toFile());
    legacy.remove("providerGeneration");
    ((ObjectNode) legacy.get("attributes")).put("providerGeneration", generation.toString());
    Files.writeString(file, JSON.writeValueAsString(legacy));
    var legacyReloaded =
        new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    assertThat(legacyReloaded.get(entry.requestId()).providerGeneration()).isNull();
  }

  @Test
  void policyPresentationUsesHostBindingRatherThanCallerAttributes() {
    var provider = provider("fixture-module");
    var tool = new ZalavaToolDescriptor("write", "Write", true);
    var context =
        new InvocationContext(
            "actor", false, Map.of("zalavaApprovalPolicyBinding", "EXACT_INVOCATION"));
    var arguments = JSON.createObjectNode().put("target", "one");
    var broad =
        requests.create(
            provider,
            tool,
            context,
            arguments,
            null,
            ZalavaToolApprovalRequests.PolicyBinding.TOOL);
    assertThat(broad.policyBinding()).isEqualTo(ZalavaToolApprovalRequests.PolicyBinding.TOOL);
    assertThat(broad.summary().allowToolPolicy()).contains("Always allow");
    var exact =
        requests.create(
            provider,
            tool,
            context,
            arguments,
            null,
            ZalavaToolApprovalRequests.PolicyBinding.EXACT_INVOCATION);
    assertThat(exact.requestId()).isNotEqualTo(broad.requestId());
    assertThat(exact.policyBinding())
        .isEqualTo(ZalavaToolApprovalRequests.PolicyBinding.EXACT_INVOCATION);
    assertThat(exact.summary().allowToolPolicy())
        .contains("exact request")
        .doesNotContain("Home Assistant");
    var unknown = requests.create(provider, tool, context, arguments);
    assertThat(unknown.policyBinding()).isEqualTo(ZalavaToolApprovalRequests.PolicyBinding.UNKNOWN);
    assertThat(unknown.summary().allowToolPolicy()).contains("scope of this policy is unavailable");
    var reopened = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    assertThat(reopened.get(exact.requestId()).policyBinding())
        .isEqualTo(ZalavaToolApprovalRequests.PolicyBinding.EXACT_INVOCATION);
  }

  @Test
  void legacyAttributesCannotSpoofTheHostPolicyBinding() throws Exception {
    var entry =
        requests.create(
            provider("fixture-module"),
            new ZalavaToolDescriptor("write", "Write", true),
            new InvocationContext("actor", false, Map.of()),
            JSON.createObjectNode());
    Path file = workspace.resolve("approval-requests").resolve(entry.requestId() + ".json");
    ObjectNode legacy = (ObjectNode) JSON.readTree(file.toFile());
    legacy.remove("policyBinding");
    ((ObjectNode) legacy.get("attributes")).put("zalavaApprovalPolicyBinding", "EXACT_INVOCATION");
    Files.writeString(file, JSON.writeValueAsString(legacy));

    var reopened = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    assertThat(reopened.get(entry.requestId()).policyBinding())
        .isEqualTo(ZalavaToolApprovalRequests.PolicyBinding.UNKNOWN);
  }

  @Test
  void exactPolicyCannotBeCreatedWhenItsArgumentsCannotBeFullyReviewed() {
    var provider = provider("fixture-module");
    var tool = new ZalavaToolDescriptor("write", "Write", true);
    var context = new InvocationContext("actor", false, Map.of());
    var arguments = JSON.createObjectNode().put("data", "x".repeat(1_001));
    assertThatThrownBy(
            () ->
                requests.create(
                    provider,
                    tool,
                    context,
                    arguments,
                    null,
                    ZalavaToolApprovalRequests.PolicyBinding.EXACT_INVOCATION))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("review limit");
    assertThat(requests.recentEntries()).isEmpty();
  }

  @Test
  void exactAndToolWideLookupsCannotSubstituteForEachOther() {
    var provider = provider("fixture-module", Map.of("tenant", "one"));
    var tool = new ZalavaToolDescriptor("write", "Write", true);
    var context =
        new InvocationContext(
            "actor",
            false,
            Map.of(
                "permissionPolicyChannel",
                "web",
                "accountRole",
                "MEMBER",
                "conversationId",
                "chat"));
    var args = JSON.createObjectNode().put("target", "one");
    var exact =
        requests.create(
            provider,
            tool,
            context,
            args,
            null,
            ZalavaToolApprovalRequests.PolicyBinding.EXACT_INVOCATION);
    requests.allowUnscopedTool(exact.requestId());
    assertThat(requests.findAllowedToolPolicy(context, provider, tool)).isEmpty();
    assertThat(
            requests.findAllowedToolPolicy(
                "actor", "test-provider", "write", provider.descriptor().scope()))
        .isEmpty();
    assertThat(requests.findAllowedToolPolicy(context, provider, tool, args)).isPresent();
    assertThat(
            requests.findAllowedToolPolicy(
                context, provider, tool, JSON.createObjectNode().put("target", "two")))
        .isEmpty();
    requests.revokeToolPolicy(exact.requestId());
    assertThat(requests.findAllowedToolPolicy(context, provider, tool, args)).isEmpty();

    var broad =
        requests.create(
            provider, tool, context, args, null, ZalavaToolApprovalRequests.PolicyBinding.TOOL);
    requests.allowUnscopedTool(broad.requestId());
    assertThat(requests.findAllowedToolPolicy(context, provider, tool)).isPresent();
    assertThat(requests.findAllowedToolPolicy(context, provider, tool, args)).isEmpty();
  }

  @Test
  void legacyUnclassifiedPolicyRetainsItsPreviousLookupBehavior() {
    var provider = provider("fixture-module");
    var tool = new ZalavaToolDescriptor("write", "Write", true);
    var context = new InvocationContext("actor", false, Map.of("permissionPolicyChannel", "web"));
    var args = JSON.createObjectNode().put("target", "one");
    var legacy = requests.create(provider, tool, context, args);
    requests.allowUnscopedTool(legacy.requestId());
    assertThat(requests.findAllowedToolPolicy(context, provider, tool)).isPresent();
    assertThat(requests.findAllowedToolPolicy(context, provider, tool, args)).isPresent();
  }

  private String addPending(String provider, String tool, String actor) {
    var entry =
        new ZalavaToolApprovalRequests.Entry(
            UUID.randomUUID().toString(),
            "2025-01-01T00:00:00Z",
            null,
            null,
            null,
            provider,
            tool,
            actor,
            Map.of(),
            Map.of(),
            List.of(),
            false,
            JSON.createObjectNode(),
            "{}",
            null,
            ZalavaToolApprovalRequests.Decision.PENDING,
            ZalavaToolApprovalRequests.ApprovalScope.ONCE);
    // Add via store and reload
    new FileSystemApprovalRequestStore(workspace).save(entry);
    return entry.requestId();
  }

  @Test
  void directChatDecisionsAreBoundToTheExactRunAndConversation() {
    var p = provider("module");
    var tool = new ZalavaToolDescriptor("stopContainer", "Stop", true);
    var args = JSON.createObjectNode().put("container", "example");
    var first =
        new InvocationContext(
            "actor",
            false,
            Map.of(
                "permissionPolicyChannel",
                "web",
                "conversationId",
                "conversation-a",
                InvocationChannelContext.RUN_ID,
                "run-1"));
    var second =
        new InvocationContext(
            "actor",
            false,
            Map.of(
                "permissionPolicyChannel",
                "web",
                "conversationId",
                "conversation-a",
                InvocationChannelContext.RUN_ID,
                "run-2"));
    var otherConversation =
        new InvocationContext(
            "actor",
            false,
            Map.of(
                "permissionPolicyChannel",
                "web",
                "conversationId",
                "conversation-b",
                InvocationChannelContext.RUN_ID,
                "run-1"));
    var pending = requests.create(p, tool, first, args);
    assertThat(requests.create(p, tool, first, args).requestId()).isEqualTo(pending.requestId());
    assertThat(requests.create(p, tool, otherConversation, args).requestId())
        .isNotEqualTo(pending.requestId());
    requests.allowUnscoped(pending.requestId());
    assertThat(
            requests.findDirectChatDecision(first, p.descriptor().providerId(), tool.name(), args))
        .hasValueSatisfying(e -> assertThat(e.requestId()).isEqualTo(pending.requestId()));
    assertThat(
            requests.findDirectChatDecision(second, p.descriptor().providerId(), tool.name(), args))
        .isEmpty();
    assertThat(requests.create(p, tool, second, args).requestId())
        .isNotEqualTo(pending.requestId());
  }

  @Test
  void approvedReadRetryRequiresExactActorConversationModuleScopeAndFreshDecision() {
    var original = provider("m-one", Map.of("root", "a"));
    var tool = new ZalavaToolDescriptor("read", "Read data", false);
    var attributes =
        Map.of(
            "accountRole",
            "MEMBER",
            "permissionPolicyChannel",
            "web",
            "conversationId",
            "conversation-a",
            "approvedModuleId",
            "m-one");
    var context = new InvocationContext("actor-a", false, attributes);
    var pending = requests.create(original, tool, context, JSON.createObjectNode(), null);
    requests.approveChatRead(pending.requestId());
    assertThat(
            requests.consumeChatReadDecision(
                new InvocationContext("actor-b", false, attributes),
                original,
                tool,
                JSON.createObjectNode()))
        .isEmpty();
    assertThat(
            requests.consumeChatReadDecision(
                context, provider("m-two", Map.of("root", "a")), tool, JSON.createObjectNode()))
        .isEmpty();
    assertThat(
            requests.consumeChatReadDecision(
                context, provider("m-one", Map.of("root", "b")), tool, JSON.createObjectNode()))
        .isEmpty();
    assertThat(
            requests.consumeChatReadDecision(
                context, original, tool, JSON.readTree("{\"different\":true}")))
        .isEmpty();
    var differentRole =
        new InvocationContext(
            "actor-a",
            false,
            Map.of(
                "accountRole",
                "ADMIN",
                "permissionPolicyChannel",
                "web",
                "conversationId",
                "conversation-a"));
    assertThat(
            requests.consumeChatReadDecision(
                differentRole, original, tool, JSON.createObjectNode()))
        .isEmpty();
    var differentConversation =
        new InvocationContext(
            "actor-a",
            false,
            Map.of(
                "accountRole",
                "MEMBER",
                "permissionPolicyChannel",
                "web",
                "conversationId",
                "conversation-b"));
    assertThat(
            requests.consumeChatReadDecision(
                differentConversation, original, tool, JSON.createObjectNode()))
        .isEmpty();
    assertThat(requests.consumeChatReadDecision(context, original, tool, JSON.createObjectNode()))
        .isPresent();
    assertThat(requests.consumeChatReadDecision(context, original, tool, JSON.createObjectNode()))
        .isEmpty();
    var expired =
        new ZalavaToolApprovalRequests.Entry(
            UUID.randomUUID().toString(),
            Instant.now().minusSeconds(400).toString(),
            Instant.now().minusSeconds(301).toString(),
            null,
            null,
            "test-provider",
            "read",
            "actor-a",
            Map.of(
                "accountRole",
                "MEMBER",
                "permissionPolicyChannel",
                "web",
                "conversationId",
                "conversation-a",
                "approvedModuleId",
                "m-one",
                "chatReadRetry",
                "true"),
            Map.of("root", "a"),
            List.of(),
            false,
            JSON.createObjectNode(),
            "{}",
            null,
            ZalavaToolApprovalRequests.Decision.ALLOWED,
            ZalavaToolApprovalRequests.ApprovalScope.ONCE);
    new FileSystemApprovalRequestStore(workspace).save(expired);
    var reloaded = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    assertThat(reloaded.consumeChatReadDecision(context, original, tool, JSON.createObjectNode()))
        .isEmpty();
  }

  @Test
  void executionOutcomeSurvivesReloadAndRequiresAnAllowedDecision() {
    String id = addPending("p", "t", "a");
    var store = new FileSystemApprovalRequestStore(workspace);
    var reloaded = new ZalavaToolApprovalRequests(store);
    assertThatThrownBy(() -> reloaded.recordExecutionOutcome(id, false))
        .isInstanceOf(IllegalStateException.class);
    reloaded.allowUnscoped(id);
    assertThat(reloaded.get(id).attributes())
        .doesNotContainKey(ZalavaToolApprovalRequests.EXECUTION_OUTCOME);
    reloaded.recordExecutionOutcome(id, false);
    var afterRestart = new ZalavaToolApprovalRequests(store);
    assertThat(afterRestart.get(id).attributes())
        .containsEntry(ZalavaToolApprovalRequests.EXECUTION_OUTCOME, "failed");
  }

  @Test
  void denyUnscopedDecidesEntry() {
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    String id = addPending("p", "t", "a");
    var reloaded = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    var denied = reloaded.denyUnscoped(id);
    assertThat(denied.decision()).isEqualTo(ZalavaToolApprovalRequests.Decision.DENIED);
  }

  @Test
  void allowUnscopedDecidesEntry() {
    String id = addPending("p", "t", "a");
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    var allowed = fresh.allowUnscoped(id);
    assertThat(allowed.decision()).isEqualTo(ZalavaToolApprovalRequests.Decision.ALLOWED);
    assertThat(allowed.approvalScope()).isEqualTo(ZalavaToolApprovalRequests.ApprovalScope.ONCE);
  }

  @Test
  void allowUnscopedToolDecidesAsToolPolicy() {
    String id = addPending("p", "t", "a");
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    var allowed = fresh.allowUnscopedTool(id);
    assertThat(allowed.decision()).isEqualTo(ZalavaToolApprovalRequests.Decision.ALLOWED);
    assertThat(allowed.approvalScope()).isEqualTo(ZalavaToolApprovalRequests.ApprovalScope.TOOL);
  }

  @Test
  void alreadyDecidedThrows() {
    String id = addPending("p", "t", "a");
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    fresh.denyUnscoped(id);
    assertThatThrownBy(() -> fresh.denyUnscoped(id))
        .isInstanceOf(ZalavaToolApprovalRequests.AlreadyDecidedException.class);
  }

  @Test
  void wrongScopeThrows() {
    var entry =
        new ZalavaToolApprovalRequests.Entry(
            UUID.randomUUID().toString(),
            "2025-01-01T00:00:00Z",
            null,
            null,
            "job-1",
            "p",
            "t",
            "a",
            Map.of(),
            Map.of(),
            List.of(),
            false,
            JSON.createObjectNode(),
            "{}",
            null,
            ZalavaToolApprovalRequests.Decision.PENDING,
            ZalavaToolApprovalRequests.ApprovalScope.ONCE);
    new FileSystemApprovalRequestStore(workspace).save(entry);
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    assertThatThrownBy(() -> fresh.denyUnscoped(entry.requestId()))
        .isInstanceOf(ZalavaToolApprovalRequests.WrongScopeException.class);
  }

  @Test
  void missingRequestThrows() {
    assertThatThrownBy(() -> requests.denyUnscoped(UUID.randomUUID().toString()))
        .isInstanceOf(ZalavaToolApprovalRequests.NotFoundException.class);
  }

  @Test
  void getThrowsForMissingId() {
    assertThatThrownBy(() -> requests.get(UUID.randomUUID().toString()))
        .isInstanceOf(ZalavaToolApprovalRequests.NotFoundException.class);
  }

  @Test
  void recentEntriesReturnsEmptyInitially() {
    assertThat(requests.recentEntries()).isEmpty();
  }

  @Test
  void activeToolPoliciesReturnsAllowedToolScope() {
    String id = addPending("p", "t", "a");
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    fresh.allowUnscopedTool(id);
    assertThat(fresh.activeToolPolicies()).hasSize(1);
  }

  @Test
  void activeToolPoliciesEmptyForOnceScope() {
    String id = addPending("p", "t", "a");
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    fresh.allowUnscoped(id);
    assertThat(fresh.activeToolPolicies()).isEmpty();
  }

  @Test
  void revokeToolPolicyDecidesRevoked() {
    String id = addPending("p", "t", "a");
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    fresh.allowUnscopedTool(id);
    var revoked = fresh.revokeToolPolicy(id);
    assertThat(revoked.decision()).isEqualTo(ZalavaToolApprovalRequests.Decision.REVOKED);
  }

  @Test
  void revokeToolPolicyThrowsForNonToolPolicy() {
    String id = addPending("p", "t", "a");
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    fresh.allowUnscoped(id);
    assertThatThrownBy(() -> fresh.revokeToolPolicy(id))
        .isInstanceOf(ZalavaToolApprovalRequests.NotToolPolicyException.class);
  }

  @Test
  void requestSummaryGeneratesPromptForNullProvider() {
    var entry =
        new ZalavaToolApprovalRequests.Entry(
            UUID.randomUUID().toString(),
            "2025-01-01T00:00:00Z",
            null,
            null,
            null,
            null,
            "t",
            "a",
            Map.of(),
            Map.of(),
            List.of(),
            false,
            JSON.createObjectNode(),
            "{}",
            null,
            ZalavaToolApprovalRequests.Decision.PENDING,
            ZalavaToolApprovalRequests.ApprovalScope.ONCE);
    var summary = entry.summary();
    assertThat(summary.prompt()).contains("unknown-provider");
  }

  @Test
  void requestSummaryTruncatesLongArgumentsJson() {
    String longArgs = "x".repeat(2000);
    var entry =
        new ZalavaToolApprovalRequests.Entry(
            UUID.randomUUID().toString(),
            "2025-01-01T00:00:00Z",
            null,
            null,
            null,
            "p",
            "t",
            "a",
            Map.of(),
            Map.of(),
            List.of(),
            false,
            null,
            longArgs,
            null,
            ZalavaToolApprovalRequests.Decision.PENDING,
            ZalavaToolApprovalRequests.ApprovalScope.ONCE);
    var summary = entry.summary();
    assertThat(summary.argumentsPreview()).endsWith("...");
  }

  @Test
  void requestSummarySideEffecting() {
    var entry =
        new ZalavaToolApprovalRequests.Entry(
            UUID.randomUUID().toString(),
            "2025-01-01T00:00:00Z",
            null,
            null,
            null,
            "p",
            "t",
            "a",
            Map.of(),
            Map.of(),
            List.of(),
            true,
            JSON.createObjectNode(),
            "{}",
            null,
            ZalavaToolApprovalRequests.Decision.PENDING,
            ZalavaToolApprovalRequests.ApprovalScope.ONCE);
    assertThat(entry.summary().effect()).isEqualTo("side-effecting");
  }

  @Test
  void requestSummaryReadOnly() {
    var entry =
        new ZalavaToolApprovalRequests.Entry(
            UUID.randomUUID().toString(),
            "2025-01-01T00:00:00Z",
            null,
            null,
            null,
            "p",
            "t",
            "a",
            Map.of(),
            Map.of(),
            List.of(),
            false,
            JSON.createObjectNode(),
            "{}",
            null,
            ZalavaToolApprovalRequests.Decision.PENDING,
            ZalavaToolApprovalRequests.ApprovalScope.ONCE);
    assertThat(entry.summary().effect()).isEqualTo("read-only");
  }

  @Test
  void durableToolPolicyRequiresTheSameActorChannelAndModule() {
    ZalavaProvider provider = provider("module-one");
    ZalavaToolDescriptor tool = new ZalavaToolDescriptor("write", "Writes data", true);
    InvocationContext telegramActor =
        new InvocationContext(
            "actor-one", false, Map.of(ZalavaToolApprovalRequests.POLICY_CHANNEL_ID, "telegram"));
    ZalavaToolApprovalRequests.Entry request =
        requests.create(
            provider,
            tool,
            telegramActor,
            JSON.createObjectNode(),
            null,
            ZalavaToolApprovalRequests.PolicyBinding.TOOL);
    String requestId = request.requestId();
    assertThat(request.summary().prompt()).contains("module-one", "telegram");
    assertThat(request.summary().allowToolPolicy()).contains("module-one", "telegram");
    requests.allowUnscopedTool(requestId);

    assertThat(requests.findAllowedToolPolicy(telegramActor, provider, tool)).isPresent();
    assertThat(
            requests.findAllowedToolPolicy(
                new InvocationContext(
                    "actor-one",
                    false,
                    Map.of(ZalavaToolApprovalRequests.POLICY_CHANNEL_ID, "web")),
                provider,
                tool))
        .isEmpty();
    assertThat(
            requests.findAllowedToolPolicy(
                new InvocationContext(
                    "actor-two",
                    false,
                    Map.of(ZalavaToolApprovalRequests.POLICY_CHANNEL_ID, "telegram")),
                provider,
                tool))
        .isEmpty();
    assertThat(requests.findAllowedToolPolicy(telegramActor, provider("module-two"), tool))
        .isEmpty();
  }

  @Test
  void revokedDurablePolicyDoesNotMatchAfterReload() {
    ZalavaProvider provider = provider("module-one");
    ZalavaToolDescriptor tool = new ZalavaToolDescriptor("write", "Writes data", true);
    InvocationContext context =
        new InvocationContext(
            "actor-one", false, Map.of(ZalavaToolApprovalRequests.POLICY_CHANNEL_ID, "telegram"));

    String requestId =
        requests.create(provider, tool, context, JSON.createObjectNode()).requestId();
    requests.allowUnscopedTool(requestId);

    ZalavaToolApprovalRequests reloaded =
        new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    assertThat(reloaded.findAllowedToolPolicy(context, provider, tool)).isPresent();

    reloaded.revokeToolPolicy(requestId);

    ZalavaToolApprovalRequests reloadedAfterRevocation =
        new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    assertThat(reloadedAfterRevocation.findAllowedToolPolicy(context, provider, tool)).isEmpty();
    assertThat(reloadedAfterRevocation.activeToolPolicies()).isEmpty();
  }

  @Test
  void expiredAndMalformedDurablePolicyExpiryFailsClosedAfterReload() {
    ZalavaProvider provider = provider("module-one");
    ZalavaToolDescriptor tool = new ZalavaToolDescriptor("write", "Writes data", true);
    InvocationContext expired =
        new InvocationContext(
            "actor-one",
            false,
            Map.of(
                ZalavaToolApprovalRequests.POLICY_CHANNEL_ID,
                "telegram",
                ZalavaToolApprovalRequests.POLICY_EXPIRES_AT,
                Instant.now().minusSeconds(1).toString()));
    String expiredId =
        requests.create(provider, tool, expired, JSON.createObjectNode()).requestId();
    requests.allowUnscopedTool(expiredId);

    InvocationContext malformed =
        new InvocationContext(
            "actor-two",
            false,
            Map.of(
                ZalavaToolApprovalRequests.POLICY_CHANNEL_ID,
                "telegram",
                ZalavaToolApprovalRequests.POLICY_EXPIRES_AT,
                "not-an-instant"));
    String malformedId =
        requests.create(provider, tool, malformed, JSON.createObjectNode()).requestId();
    requests.allowUnscopedTool(malformedId);

    ZalavaToolApprovalRequests reloaded =
        new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));

    assertThat(reloaded.findAllowedToolPolicy(expired, provider, tool)).isEmpty();
    assertThat(reloaded.findAllowedToolPolicy(malformed, provider, tool)).isEmpty();
    assertThat(reloaded.activeToolPolicies()).isEmpty();
  }

  @Test
  void selectsTheNarrowestMatchingPolicyDeterministically() {
    ZalavaProvider provider = provider("module-one", Map.of("root", "workspace", "tenant", "home"));
    ZalavaToolDescriptor tool = new ZalavaToolDescriptor("write", "Writes data", true);
    InvocationContext context =
        new InvocationContext(
            "actor-one", false, Map.of(ZalavaToolApprovalRequests.POLICY_CHANNEL_ID, "telegram"));
    FileSystemApprovalRequestStore store = new FileSystemApprovalRequestStore(workspace);
    store.save(
        policyEntry("00000000-0000-0000-0000-000000000001", provider, tool, context, Map.of()));
    store.save(
        policyEntry(
            "00000000-0000-0000-0000-000000000002",
            provider,
            tool,
            context,
            Map.of("root", "workspace")));

    ZalavaToolApprovalRequests reloaded = new ZalavaToolApprovalRequests(store);

    assertThat(reloaded.findAllowedToolPolicy(context, provider, tool))
        .map(ZalavaToolApprovalRequests.Entry::requestId)
        .contains("00000000-0000-0000-0000-000000000002");
  }

  @Test
  void narrowsAnActivePolicyWithoutAllowingScopeOrExpiryWidening() {
    ZalavaProvider provider = provider("module-one", Map.of("root", "workspace", "tenant", "home"));
    ZalavaToolDescriptor tool = new ZalavaToolDescriptor("write", "Writes data", true);
    InvocationContext context =
        new InvocationContext(
            "actor-one", false, Map.of(ZalavaToolApprovalRequests.POLICY_CHANNEL_ID, "telegram"));
    FileSystemApprovalRequestStore store = new FileSystemApprovalRequestStore(workspace);
    String requestId = "00000000-0000-0000-0000-000000000003";
    store.save(policyEntry(requestId, provider, tool, context, Map.of()));
    ZalavaToolApprovalRequests managed = new ZalavaToolApprovalRequests(store);
    Instant expiry = Instant.now().plusSeconds(60);

    ZalavaToolApprovalRequests.Entry narrowed =
        managed.narrowToolPolicy(requestId, Map.of("root", "workspace"), expiry);

    assertThat(narrowed.scope()).containsExactly(Map.entry("root", "workspace"));
    assertThat(narrowed.attributes())
        .containsEntry(ZalavaToolApprovalRequests.POLICY_EXPIRES_AT, expiry.toString());
    assertThat(managed.findAllowedToolPolicy(context, provider, tool)).isPresent();
    assertThatThrownBy(() -> managed.narrowToolPolicy(requestId, Map.of(), null))
        .isInstanceOf(ZalavaToolApprovalRequests.PolicyNarrowingException.class);
    assertThatThrownBy(
            () ->
                managed.narrowToolPolicy(
                    requestId, Map.of("root", "workspace"), expiry.plusSeconds(1)))
        .isInstanceOf(ZalavaToolApprovalRequests.PolicyNarrowingException.class);
  }

  @Test
  void clearRemovesAllEntries() {
    addPending("p", "t", "a");
    var fresh = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(workspace));
    fresh.clear();
    assertThat(fresh.recentEntries()).isEmpty();
  }

  private static ZalavaToolApprovalRequests.Entry policyEntry(
      String requestId,
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      InvocationContext context,
      Map<String, String> scope) {
    return new ZalavaToolApprovalRequests.Entry(
        requestId,
        "2026-01-01T00:00:00Z",
        "2026-01-01T00:00:00Z",
        null,
        null,
        provider.descriptor().providerId(),
        tool.name(),
        context.actorId(),
        Map.of(
            ZalavaToolApprovalRequests.POLICY_CHANNEL_ID,
            "telegram",
            ZalavaToolApprovalRequests.POLICY_MODULE_ID,
            provider.descriptor().moduleId()),
        scope,
        List.of(),
        true,
        JSON.createObjectNode(),
        "{}",
        null,
        ZalavaToolApprovalRequests.Decision.ALLOWED,
        ZalavaToolApprovalRequests.ApprovalScope.TOOL);
  }

  private static ZalavaProvider provider(String moduleId) {
    return provider(moduleId, Map.of());
  }

  private static ZalavaProvider provider(String moduleId, Map<String, String> scope) {
    return new ZalavaProvider() {
      @Override
      public ProviderDescriptor descriptor() {
        return new ProviderDescriptor(
            "test-provider",
            moduleId,
            "test",
            "Test provider",
            "Test provider",
            "1",
            ProviderCapabilities.toolsOnly(),
            List.of(),
            scope);
      }

      @Override
      public ProviderCapabilities capabilities() {
        return ProviderCapabilities.toolsOnly();
      }

      @Override
      public List<ZalavaToolDescriptor> listTools() {
        return List.of();
      }
    };
  }
}
