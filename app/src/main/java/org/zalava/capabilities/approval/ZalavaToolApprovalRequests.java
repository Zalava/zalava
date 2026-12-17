package org.zalava.capabilities.approval;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.zalava.api.InvocationContext;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.capabilities.approval.adapter.out.filesystem.FileSystemApprovalRequestStore;
import org.zalava.capabilities.approval.application.port.out.ApprovalRequestStore;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.channels.application.InvocationChannelContext;
import org.zalava.tasks.domain.ActorTaskExecutionReference;
import org.zalava.tasks.domain.ActorTaskReference;
import org.zalava.tasks.domain.TaskReference;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

@Component
public class ZalavaToolApprovalRequests {

  private static final int MAX_ENTRIES = 50;
  public static final String ACTOR_TASK_REFERENCE = "actorTaskReference";
  static final String POLICY_CHANNEL_ID = "permissionPolicyChannel";
  static final String POLICY_EXPIRES_AT = "permissionPolicyExpiresAt";
  static final String POLICY_MODULE_ID = "permissionPolicyModule";
  private static final String POLICY_BINDING = "zalavaApprovalPolicyBinding";

  public enum PolicyBinding {
    EXACT_INVOCATION,
    TOOL,
    UNKNOWN
  }

  private final ArrayDeque<Entry> entries = new ArrayDeque<>();

  private final ApprovalRequestStore store;

  public ZalavaToolApprovalRequests() {
    store = null;
  }

  public ZalavaToolApprovalRequests(ApprovalRequestStore store) {
    this.store = store;
    loadEntries();
  }

  @Autowired
  public ZalavaToolApprovalRequests(@Value("${agent.workspace:Unknown}") Resource workspace)
      throws java.io.IOException {
    this(new FileSystemApprovalRequestStore(workspace.getFilePath()));
  }

  public synchronized Entry create(
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      InvocationContext context,
      JsonNode arguments) {
    return create(provider, tool, context, arguments, null);
  }

  public synchronized Entry create(
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      InvocationContext context,
      JsonNode arguments,
      TaskReference taskReference) {
    return create(provider, tool, context, arguments, taskReference, PolicyBinding.UNKNOWN);
  }

  public synchronized Entry create(
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      InvocationContext context,
      JsonNode arguments,
      TaskReference taskReference,
      PolicyBinding binding) {
    return create(provider, tool, context, arguments, taskReference, binding, null);
  }

  public synchronized Entry create(
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      InvocationContext context,
      JsonNode arguments,
      TaskReference taskReference,
      PolicyBinding binding,
      UUID providerGeneration) {
    Objects.requireNonNull(binding);
    if (providerGeneration != null && binding != PolicyBinding.EXACT_INVOCATION)
      throw new IllegalArgumentException("Provider generation requires an exact approval");
    String argumentsJson = json(arguments);
    if (binding == PolicyBinding.EXACT_INVOCATION
        && argumentsJson.length() > RequestSummary.MAX_ARGUMENTS_PREVIEW) {
      throw new IllegalArgumentException("Exact approval arguments exceed the review limit");
    }
    return entries.stream()
        .filter(entry -> entry.actorId().equals(context.actorId()))
        .filter(
            entry ->
                Objects.equals(
                    entry.attributes().get(ACTOR_TASK_REFERENCE),
                    context.attributes().get(ACTOR_TASK_REFERENCE)))
        .filter(
            entry ->
                Objects.equals(
                    entry.attributes().get("accountRole"), context.attributes().get("accountRole")))
        .filter(entry -> channel(entry.attributes()).equals(channel(context.attributes())))
        .filter(entry -> entry.policyBinding() == binding)
        .filter(entry -> Objects.equals(entry.providerGeneration(), providerGeneration))
        .filter(entry -> sameDirectChatRun(entry, context))
        .filter(entry -> entry.decision() == Decision.PENDING)
        .filter(
            entry ->
                taskReference == null
                    ? entry.matchesUnscoped(
                        context.actorId(),
                        provider.descriptor().providerId(),
                        tool.name(),
                        argumentsJson)
                    : entry.matches(
                        taskReference,
                        provider.descriptor().providerId(),
                        tool.name(),
                        argumentsJson))
        .findFirst()
        .orElseGet(
            () ->
                add(
                    provider,
                    tool,
                    context,
                    arguments,
                    argumentsJson,
                    taskReference,
                    binding,
                    providerGeneration));
  }

  public static final String EXECUTION_OUTCOME = "approvalExecutionOutcome";
  public static final String DECISION_FEEDBACK = "approvalDecisionFeedback";

  public synchronized void recordDecisionFeedback(String requestId, String feedback) {
    if (feedback == null || feedback.isBlank()) return;
    Entry existing = find(requestId);
    Map<String, String> attributes = new LinkedHashMap<>(existing.attributes());
    attributes.put(DECISION_FEEDBACK, feedback);
    replace(
        existing,
        existing.withPolicy(existing.scope(), Map.copyOf(attributes), existing.decidedAt()));
  }

  public synchronized boolean hasDirectApprovalForRun(String runId) {
    if (runId == null || runId.isBlank()) return false;
    return entries.stream()
        .anyMatch(
            entry ->
                entry.taskReference() == null
                    && !entry.attributes().containsKey(ACTOR_TASK_REFERENCE)
                    && runId.equals(runIdOf(entry.attributes())));
  }

  public static String runIdOf(Map<String, String> attributes) {
    if (attributes == null) return "";
    String runId = attributes.getOrDefault(InvocationChannelContext.RUN_ID, "");
    return !runId.isBlank() ? runId : attributes.getOrDefault("agentRunId", "");
  }

  public synchronized void recordExecutionOutcome(String requestId, boolean succeeded) {
    Entry existing = find(requestId);
    if (existing.decision() != Decision.ALLOWED) {
      throw new IllegalStateException("Approval is not allowed");
    }
    Map<String, String> attributes = new LinkedHashMap<>(existing.attributes());
    attributes.put(EXECUTION_OUTCOME, succeeded ? "succeeded" : "failed");
    replace(
        existing,
        existing.withPolicy(existing.scope(), Map.copyOf(attributes), existing.decidedAt()));
  }

  public synchronized Entry allowUnscoped(String requestId) {
    return decideUnscoped(requestId, Decision.ALLOWED, ApprovalScope.ONCE);
  }

  public synchronized Entry allowUnscopedTool(String requestId) {
    return decideUnscoped(requestId, Decision.ALLOWED, ApprovalScope.TOOL);
  }

  public synchronized Entry allow(String requestId, TaskReference taskReference) {
    return decide(requestId, taskReference, Decision.ALLOWED, ApprovalScope.ONCE);
  }

  public synchronized Entry allowTool(String requestId, TaskReference taskReference) {
    return decide(requestId, taskReference, Decision.ALLOWED, ApprovalScope.TOOL);
  }

  public synchronized Entry denyUnscoped(String requestId) {
    return decideUnscoped(requestId, Decision.DENIED, ApprovalScope.ONCE);
  }

  public synchronized Entry deny(String requestId, TaskReference taskReference) {
    return decide(requestId, taskReference, Decision.DENIED, ApprovalScope.ONCE);
  }

  public synchronized Entry revokeToolPolicy(String requestId) {
    Entry existing = find(requestId);
    if (existing.decision() != Decision.ALLOWED || existing.approvalScope() != ApprovalScope.TOOL) {
      throw new NotToolPolicyException(requestId);
    }
    return replace(
        existing,
        existing.withDecision(Decision.REVOKED, ApprovalScope.TOOL, Instant.now().toString()));
  }

  /** Restricts a durable policy without granting any scope or time it did not already have. */
  public synchronized Entry narrowToolPolicy(
      String requestId, Map<String, String> narrowedScope, Instant expiresAt) {
    Entry existing = find(requestId);
    if (!existing.isActiveToolPolicy()) throw new NotToolPolicyException(requestId);
    Map<String, String> requestedScope =
        narrowedScope == null ? Map.of() : Map.copyOf(narrowedScope);
    if (!requestedScope.entrySet().containsAll(existing.scope().entrySet())) {
      throw new PolicyNarrowingException(requestId, "cannot remove an existing scope constraint");
    }
    if (expiresAt != null) {
      if (!expiresAt.isAfter(Instant.now())) {
        throw new PolicyNarrowingException(requestId, "expiry must be in the future");
      }
      existing
          .expiresAt()
          .ifPresent(
              currentExpiry -> {
                if (expiresAt.isAfter(currentExpiry)) {
                  throw new PolicyNarrowingException(requestId, "cannot extend an existing expiry");
                }
              });
    }
    Map<String, String> attributes = new LinkedHashMap<>(existing.attributes());
    if (expiresAt != null) attributes.put(POLICY_EXPIRES_AT, expiresAt.toString());
    return replace(
        existing, existing.withPolicy(requestedScope, attributes, Instant.now().toString()));
  }

  public synchronized Optional<Entry> consumeDecision(
      TaskReference taskReference, String providerId, String toolName, JsonNode arguments) {
    String argumentsJson = json(arguments);
    return entries.stream()
        .filter(entry -> entry.consumedAt() == null)
        .filter(
            entry -> entry.decision() == Decision.ALLOWED || entry.decision() == Decision.DENIED)
        .filter(entry -> entry.matches(taskReference, providerId, toolName, argumentsJson))
        .findFirst()
        .map(entry -> replace(entry, entry.withConsumed(Instant.now().toString())));
  }

  /** Consume one approved read only in the original actor, role and web conversation. */
  public synchronized Optional<Entry> consumeChatReadDecision(
      InvocationContext context,
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      JsonNode arguments) {
    String conversation = context.attributes().get("conversationId");
    String role = context.attributes().get("accountRole");
    if (conversation == null
        || conversation.isBlank()
        || role == null
        || !"web".equals(context.attributes().get("permissionPolicyChannel")))
      return Optional.empty();
    String argumentsJson = json(arguments);
    Instant now = Instant.now();
    Instant oldest = now.minusSeconds(300);
    Map<String, String> scope =
        provider.descriptor().scope() == null ? Map.of() : provider.descriptor().scope();
    return entries.stream()
        .filter(
            entry ->
                entry.taskReference() == null
                    && !entry.sideEffecting()
                    && entry.consumedAt() == null)
        .filter(
            entry ->
                entry.decision() == Decision.ALLOWED && entry.approvalScope() == ApprovalScope.ONCE)
        .filter(entry -> isFreshDecision(entry, oldest, now))
        .filter(
            entry ->
                entry.matchesUnscoped(
                    context.actorId(),
                    provider.descriptor().providerId(),
                    tool.name(),
                    argumentsJson))
        .filter(entry -> "true".equals(entry.attributes().get("chatReadRetry")))
        .filter(
            entry ->
                provider.descriptor().moduleId().equals(entry.attributes().get("approvedModuleId"))
                    && entry.scope().equals(scope))
        .filter(
            entry ->
                conversation.equals(entry.attributes().get("conversationId"))
                    && role.equals(entry.attributes().get("accountRole")))
        .filter(entry -> "web".equals(entry.attributes().get("permissionPolicyChannel")))
        .findFirst()
        .map(entry -> replace(entry, entry.withConsumed(Instant.now().toString())));
  }

  /** Consume an approved host callback only for the original authenticated Chat invocation. */
  public synchronized Optional<Entry> consumeChatHostDecision(
      InvocationContext context,
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      JsonNode arguments) {
    String conversation = context.attributes().get("conversationId");
    String role = context.attributes().get("accountRole");
    if (conversation == null
        || conversation.isBlank()
        || role == null
        || !"web".equals(context.attributes().get("permissionPolicyChannel")))
      return Optional.empty();
    String argumentsJson = json(arguments);
    Instant now = Instant.now();
    Map<String, String> scope =
        provider.descriptor().scope() == null ? Map.of() : provider.descriptor().scope();
    return entries.stream()
        .filter(
            entry ->
                entry.taskReference() == null
                    && entry.consumedAt() == null
                    && entry.sideEffecting() == tool.sideEffecting())
        .filter(
            entry ->
                entry.decision() == Decision.ALLOWED && entry.approvalScope() == ApprovalScope.ONCE)
        .filter(entry -> isFreshDecision(entry, now.minusSeconds(300), now))
        .filter(
            entry ->
                entry.matchesUnscoped(
                    context.actorId(),
                    provider.descriptor().providerId(),
                    tool.name(),
                    argumentsJson))
        .filter(entry -> "true".equals(entry.attributes().get("hostCallbackRetry")))
        .filter(
            entry ->
                provider.descriptor().moduleId().equals(entry.attributes().get("approvedModuleId"))
                    && entry.scope().equals(scope))
        .filter(
            entry ->
                conversation.equals(entry.attributes().get("conversationId"))
                    && role.equals(entry.attributes().get("accountRole")))
        .filter(entry -> "web".equals(entry.attributes().get("permissionPolicyChannel")))
        .findFirst()
        .map(entry -> replace(entry, entry.withConsumed(Instant.now().toString())));
  }

  public synchronized Entry approveChatHostOperation(String requestId) {
    Entry existing = find(requestId);
    if (!"true".equals(existing.attributes().get("hostCallbackRetry"))
        || existing.taskReference() != null
        || existing.attributes().getOrDefault("conversationId", "").isBlank()
        || !"web".equals(existing.attributes().get("permissionPolicyChannel")))
      throw new WrongScopeException(requestId);
    return decideUnscoped(requestId, Decision.ALLOWED, ApprovalScope.ONCE);
  }

  private static boolean isFreshDecision(Entry entry, Instant oldest, Instant now) {
    try {
      if (entry.decidedAt() == null) return false;
      Instant decided = Instant.parse(entry.decidedAt());
      return decided.isAfter(oldest) && !decided.isAfter(now);
    } catch (DateTimeParseException invalid) {
      return false;
    }
  }

  public synchronized Entry approveChatRead(String requestId) {
    Entry existing = find(requestId);
    if (existing.sideEffecting()
        || existing.taskReference() != null
        || existing.attributes().getOrDefault("conversationId", "").isBlank()
        || !"web".equals(existing.attributes().get("permissionPolicyChannel")))
      throw new WrongScopeException(requestId);
    Entry allowed = decideUnscoped(requestId, Decision.ALLOWED, ApprovalScope.ONCE);
    Map<String, String> attributes = new LinkedHashMap<>(allowed.attributes());
    attributes.put("chatReadRetry", "true");
    return replace(
        allowed, allowed.withPolicy(allowed.scope(), Map.copyOf(attributes), allowed.decidedAt()));
  }

  public synchronized Optional<Entry> findUnscopedDecision(
      String actorId, String providerId, String toolName, JsonNode arguments) {
    String argumentsJson = json(arguments);
    return entries.stream()
        .filter(
            entry -> entry.decision() == Decision.ALLOWED || entry.decision() == Decision.DENIED)
        .filter(entry -> entry.matchesUnscoped(actorId, providerId, toolName, argumentsJson))
        .findFirst();
  }

  public synchronized Optional<Entry> findDirectChatDecision(
      InvocationContext context, String providerId, String toolName, JsonNode arguments) {
    if (context.attributes().getOrDefault(InvocationChannelContext.RUN_ID, "").isBlank()
        || context.attributes().getOrDefault("conversationId", "").isBlank())
      return Optional.empty();
    String argumentsJson = json(arguments);
    return entries.stream()
        .filter(
            entry -> entry.decision() == Decision.ALLOWED || entry.decision() == Decision.DENIED)
        .filter(
            entry -> entry.matchesUnscoped(context.actorId(), providerId, toolName, argumentsJson))
        .filter(entry -> sameDirectChatRun(entry, context))
        .findFirst();
  }

  public synchronized Optional<Entry> findScopedDecision(
      InvocationContext context,
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      JsonNode arguments) {
    String argumentsJson = json(arguments);
    return entries.stream()
        .filter(
            entry -> entry.decision() == Decision.ALLOWED || entry.decision() == Decision.DENIED)
        .filter(
            entry ->
                entry.matchesUnscoped(
                    context.actorId(),
                    provider.descriptor().providerId(),
                    tool.name(),
                    argumentsJson))
        .filter(
            entry ->
                Objects.equals(
                    entry.attributes().get("approvedModuleId"), provider.descriptor().moduleId()))
        .filter(entry -> entry.scope().equals(provider.descriptor().scope()))
        .filter(entry -> channel(entry.attributes()).equals(channel(context.attributes())))
        .filter(
            entry ->
                Objects.equals(
                    entry.attributes().get("conversationId"),
                    context.attributes().get("conversationId")))
        .filter(
            entry ->
                Objects.equals(
                    entry.attributes().get("accountRole"), context.attributes().get("accountRole")))
        .filter(entry -> sameDirectChatRun(entry, context))
        .findFirst();
  }

  private static boolean sameDirectChatRun(Entry entry, InvocationContext context) {
    if (!"web".equals(context.attributes().get("permissionPolicyChannel"))
        || context.attributes().containsKey(ACTOR_TASK_REFERENCE)
        || context.attributes().getOrDefault("conversationId", "").isBlank()) return true;
    String runId = runIdOf(context.attributes());
    return !runId.isBlank()
        && runId.equals(runIdOf(entry.attributes()))
        && context
            .attributes()
            .get("conversationId")
            .equals(entry.attributes().get("conversationId"));
  }

  public synchronized Optional<Entry> findAllowedToolPolicy(
      String actorId, String providerId, String toolName, Map<String, String> providerScope) {
    return entries.stream()
        .filter(entry -> entry.decision() == Decision.ALLOWED)
        .filter(entry -> entry.approvalScope() == ApprovalScope.TOOL)
        .filter(Entry::mayMatchToolWidePolicy)
        .filter(entry -> entry.actorId().equals(actorId))
        .filter(entry -> entry.providerId().equals(providerId))
        .filter(entry -> entry.toolName().equals(toolName))
        .filter(entry -> entry.scope().equals(providerScope == null ? Map.of() : providerScope))
        .findFirst();
  }

  public synchronized Optional<Entry> findAllowedToolPolicy(
      InvocationContext context, ZalavaProvider provider, ZalavaToolDescriptor tool) {
    String channel = channel(context.attributes());
    return entries.stream()
        .filter(Entry::mayMatchToolWidePolicy)
        .filter(entry -> entry.matchesPolicy(context.actorId(), provider, tool, channel))
        .max(
            Comparator.comparingInt(Entry::policySpecificity)
                .thenComparing(Entry::decidedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(Entry::requestId));
  }

  public synchronized List<Entry> activeToolPolicies() {
    return entries.stream().filter(Entry::isActiveToolPolicy).toList();
  }

  public synchronized Optional<Entry> findAllowedToolPolicy(
      InvocationContext context,
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      JsonNode arguments) {
    String channel = channel(context.attributes());
    return entries.stream()
        .filter(Entry::mayMatchExactPolicy)
        .filter(entry -> entry.matchesPolicy(context.actorId(), provider, tool, channel))
        .filter(entry -> entry.arguments().equals(arguments))
        .filter(entry -> entry.scope().equals(provider.descriptor().scope()))
        .filter(
            entry ->
                Objects.equals(
                    entry.attributes().get("conversationId"),
                    context.attributes().get("conversationId")))
        .filter(
            entry ->
                Objects.equals(
                    entry.attributes().get("accountRole"), context.attributes().get("accountRole")))
        .max(
            Comparator.comparing(Entry::decidedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(Entry::requestId));
  }

  public synchronized Entry get(String requestId) {
    return find(requestId);
  }

  public synchronized boolean hasPending(TaskReference taskReference) {
    return entries.stream()
        .anyMatch(
            entry -> entry.decision() == Decision.PENDING && entry.hasTaskReference(taskReference));
  }

  public synchronized List<Entry> pendingFor(TaskReference taskReference) {
    return entries.stream()
        .filter(entry -> entry.decision() == Decision.PENDING)
        .filter(entry -> entry.hasTaskReference(taskReference))
        .toList();
  }

  public synchronized List<Entry> unconsumedDecisionsFor(TaskReference taskReference) {
    return entries.stream()
        .filter(
            entry -> entry.decision() == Decision.ALLOWED || entry.decision() == Decision.DENIED)
        .filter(entry -> entry.consumedAt() == null)
        .filter(entry -> entry.hasTaskReference(taskReference))
        .toList();
  }

  public synchronized boolean hasPending(Actor actor, ActorTaskReference taskReference) {
    return entries.stream()
        .anyMatch(
            entry ->
                entry.decision() == Decision.PENDING
                    && matchesActorTask(entry, actor, taskReference));
  }

  public synchronized List<Entry> pendingFor(Actor actor, ActorTaskReference taskReference) {
    return entries.stream()
        .filter(entry -> entry.decision() == Decision.PENDING)
        .filter(entry -> matchesActorTask(entry, actor, taskReference))
        .toList();
  }

  public synchronized List<Entry> entriesFor(Actor actor, ActorTaskReference taskReference) {
    return entries.stream().filter(entry -> matchesActorTask(entry, actor, taskReference)).toList();
  }

  public synchronized List<Entry> unconsumedDecisionsFor(
      Actor actor, ActorTaskReference taskReference) {
    return entries.stream()
        .filter(
            entry -> entry.decision() == Decision.ALLOWED || entry.decision() == Decision.DENIED)
        .filter(entry -> entry.consumedAt() == null)
        .filter(entry -> matchesActorTask(entry, actor, taskReference))
        .toList();
  }

  public synchronized Entry get(Actor actor, ActorTaskReference taskReference, String requestId) {
    Entry entry = find(requestId);
    if (!matchesActorTask(entry, actor, taskReference)) throw new NotFoundException(requestId);
    return entry;
  }

  public synchronized List<Entry> recentEntries() {
    return List.copyOf(new ArrayList<>(entries));
  }

  public synchronized List<Entry> recentActorTaskEntries(Actor actor) {
    return entries.stream()
        .filter(entry -> actor.accountId().toString().equals(entry.actorId()))
        .filter(entry -> entry.attributes().containsKey(ACTOR_TASK_REFERENCE))
        .toList();
  }

  public synchronized void clear() {
    entries.clear();
    if (store != null) entries.forEach(entry -> store.delete(entry.requestId()));
  }

  private Entry add(
      ZalavaProvider provider,
      ZalavaToolDescriptor tool,
      InvocationContext context,
      JsonNode arguments,
      String argumentsJson,
      TaskReference taskReference,
      PolicyBinding binding,
      UUID providerGeneration) {
    Map<String, String> attributes = new LinkedHashMap<>(context.attributes());
    attributes.remove(POLICY_BINDING);
    attributes.put(POLICY_CHANNEL_ID, channel(context.attributes()));
    attributes.put(POLICY_MODULE_ID, provider.descriptor().moduleId());
    Entry entry =
        new Entry(
            UUID.randomUUID().toString(),
            Instant.now().toString(),
            null,
            null,
            taskReference == null ? null : taskReference.path(),
            provider.descriptor().providerId(),
            tool.name(),
            context.actorId(),
            attributes,
            provider.descriptor().scope(),
            tool.policyTags(),
            tool.sideEffecting(),
            arguments.deepCopy(),
            argumentsJson,
            RequestSummary.from(
                provider.descriptor().providerId(),
                tool.name(),
                context.actorId(),
                provider.descriptor().scope(),
                tool.policyTags(),
                tool.sideEffecting(),
                argumentsJson,
                provider.descriptor().moduleId(),
                attributes.get(POLICY_CHANNEL_ID),
                binding),
            Decision.PENDING,
            ApprovalScope.ONCE,
            binding,
            providerGeneration);
    entries.addFirst(entry);
    persist(entry);
    while (entries.size() > MAX_ENTRIES) {
      delete(entries.removeLast());
    }
    return entry;
  }

  private Entry decide(
      String requestId,
      TaskReference taskReference,
      Decision decision,
      ApprovalScope approvalScope) {
    Entry existing = find(requestId);
    if (!existing.hasTaskReference(taskReference)) {
      throw new NotFoundException(requestId);
    }
    return decide(existing, decision, approvalScope);
  }

  private Entry decideUnscoped(String requestId, Decision decision, ApprovalScope approvalScope) {
    Entry existing = find(requestId);
    if (existing.taskReference() != null) {
      throw new WrongScopeException(requestId);
    }
    return decide(existing, decision, approvalScope);
  }

  private Entry decide(Entry existing, Decision decision, ApprovalScope approvalScope) {
    if (existing.decision() != Decision.PENDING) {
      throw new AlreadyDecidedException(existing.requestId());
    }
    return replace(
        existing, existing.withDecision(decision, approvalScope, Instant.now().toString()));
  }

  private Entry find(String requestId) {
    return entries.stream()
        .filter(entry -> entry.requestId().equals(requestId))
        .findFirst()
        .orElseThrow(() -> new NotFoundException(requestId));
  }

  private Entry replace(Entry existing, Entry replacement) {
    List<Entry> updated = new ArrayList<>(entries.size());
    boolean replaced = false;
    for (Entry item : entries) {
      if (!replaced && item == existing) {
        updated.add(replacement);
        replaced = true;
      } else {
        updated.add(item);
      }
    }
    if (!replaced) {
      updated.addFirst(replacement);
    }
    entries.clear();
    entries.addAll(updated);
    persist(replacement);
    return replacement;
  }

  private void loadEntries() {
    if (store == null) return;
    List<Entry> loaded = store.load();
    loaded.stream().limit(MAX_ENTRIES).forEach(entries::addLast);
    loaded.stream().skip(MAX_ENTRIES).forEach(entry -> store.delete(entry.requestId()));
  }

  private void persist(Entry entry) {
    if (store != null) store.save(entry);
  }

  private void delete(Entry entry) {
    if (store != null) store.delete(entry.requestId());
  }

  private static String channel(Map<String, String> attributes) {
    String channel = attributes.get(POLICY_CHANNEL_ID);
    return channel == null || channel.isBlank() ? "unknown" : channel;
  }

  private static String json(JsonNode arguments) {
    try {
      return new tools.jackson.databind.ObjectMapper().writeValueAsString(arguments);
    } catch (JacksonException ex) {
      throw new IllegalArgumentException(
          "Unable to retain Zalava tool approval request arguments", ex);
    }
  }

  private static boolean matchesActorTask(
      Entry entry, Actor actor, ActorTaskReference taskReference) {
    String encoded = new ActorTaskExecutionReference(actor, taskReference).encode();
    return actor.accountId().toString().equals(entry.actorId())
        && encoded.equals(entry.attributes().get(ACTOR_TASK_REFERENCE));
  }

  public enum Decision {
    PENDING,
    ALLOWED,
    DENIED,
    REVOKED
  }

  public enum ApprovalScope {
    ONCE,
    TOOL
  }

  public record Entry(
      String requestId,
      String createdAt,
      String decidedAt,
      String consumedAt,
      String taskReference,
      String providerId,
      String toolName,
      String actorId,
      Map<String, String> attributes,
      Map<String, String> scope,
      List<String> policyTags,
      boolean sideEffecting,
      JsonNode arguments,
      String argumentsJson,
      RequestSummary summary,
      Decision decision,
      ApprovalScope approvalScope,
      PolicyBinding policyBinding,
      UUID providerGeneration) {
    public Entry {
      attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
      scope = scope == null ? Map.of() : Map.copyOf(scope);
      policyTags = policyTags == null ? List.of() : List.copyOf(policyTags);
      approvalScope = approvalScope == null ? ApprovalScope.ONCE : approvalScope;
      policyBinding = policyBinding == null ? PolicyBinding.UNKNOWN : policyBinding;
      summary =
          summary == null
              ? RequestSummary.from(
                  providerId, toolName, actorId, scope, policyTags, sideEffecting, argumentsJson)
              : summary;
    }

    public Entry(
        String requestId,
        String createdAt,
        String decidedAt,
        String consumedAt,
        String taskReference,
        String providerId,
        String toolName,
        String actorId,
        Map<String, String> attributes,
        Map<String, String> scope,
        List<String> policyTags,
        boolean sideEffecting,
        JsonNode arguments,
        String argumentsJson,
        RequestSummary summary,
        Decision decision,
        ApprovalScope approvalScope,
        PolicyBinding policyBinding) {
      this(
          requestId,
          createdAt,
          decidedAt,
          consumedAt,
          taskReference,
          providerId,
          toolName,
          actorId,
          attributes,
          scope,
          policyTags,
          sideEffecting,
          arguments,
          argumentsJson,
          summary,
          decision,
          approvalScope,
          policyBinding,
          null);
    }

    public Entry(
        String requestId,
        String createdAt,
        String decidedAt,
        String consumedAt,
        String taskReference,
        String providerId,
        String toolName,
        String actorId,
        Map<String, String> attributes,
        Map<String, String> scope,
        List<String> policyTags,
        boolean sideEffecting,
        JsonNode arguments,
        String argumentsJson,
        RequestSummary summary,
        Decision decision,
        ApprovalScope approvalScope) {
      this(
          requestId,
          createdAt,
          decidedAt,
          consumedAt,
          taskReference,
          providerId,
          toolName,
          actorId,
          attributes,
          scope,
          policyTags,
          sideEffecting,
          arguments,
          argumentsJson,
          summary,
          decision,
          approvalScope,
          PolicyBinding.UNKNOWN);
    }

    boolean mayMatchToolWidePolicy() {
      return policyBinding() != PolicyBinding.EXACT_INVOCATION;
    }

    boolean mayMatchExactPolicy() {
      return policyBinding() != PolicyBinding.TOOL;
    }

    boolean hasTaskReference(TaskReference reference) {
      return reference != null && reference.path().equals(taskReference);
    }

    boolean matches(
        TaskReference reference, String providerId, String toolName, String argumentsJson) {
      return hasTaskReference(reference)
          && this.providerId.equals(providerId)
          && this.toolName.equals(toolName)
          && this.argumentsJson.equals(argumentsJson);
    }

    boolean matchesUnscoped(
        String actorId, String providerId, String toolName, String argumentsJson) {
      return taskReference == null
          && this.actorId.equals(actorId)
          && this.providerId.equals(providerId)
          && this.toolName.equals(toolName)
          && this.argumentsJson.equals(argumentsJson);
    }

    boolean isActiveToolPolicy() {
      if (decision != Decision.ALLOWED || approvalScope != ApprovalScope.TOOL) return false;
      String expiresAt = attributes.get(POLICY_EXPIRES_AT);
      if (expiresAt == null || expiresAt.isBlank()) return true;
      try {
        return Instant.now().isBefore(Instant.parse(expiresAt));
      } catch (RuntimeException exception) {
        return false;
      }
    }

    Optional<Instant> expiresAt() {
      String expiresAt = attributes.get(POLICY_EXPIRES_AT);
      if (expiresAt == null || expiresAt.isBlank()) return Optional.empty();
      try {
        return Optional.of(Instant.parse(expiresAt));
      } catch (RuntimeException exception) {
        return Optional.empty();
      }
    }

    boolean matchesPolicy(
        String actorId, ZalavaProvider provider, ZalavaToolDescriptor tool, String channel) {
      return isActiveToolPolicy()
          && this.actorId.equals(actorId)
          && this.providerId.equals(provider.descriptor().providerId())
          && this.toolName.equals(tool.name())
          && provider.descriptor().scope().entrySet().containsAll(this.scope.entrySet())
          && provider.descriptor().moduleId().equals(attributes.get(POLICY_MODULE_ID))
          && channel.equals(attributes.get(POLICY_CHANNEL_ID));
    }

    int policySpecificity() {
      return scope.size();
    }

    Entry withDecision(Decision decision, ApprovalScope approvalScope, String decidedAt) {
      return new Entry(
          requestId,
          createdAt,
          decidedAt,
          consumedAt,
          taskReference,
          providerId,
          toolName,
          actorId,
          attributes,
          scope,
          policyTags,
          sideEffecting,
          arguments,
          argumentsJson,
          summary,
          decision,
          approvalScope,
          policyBinding,
          providerGeneration);
    }

    Entry withConsumed(String consumedAt) {
      return new Entry(
          requestId,
          createdAt,
          decidedAt,
          consumedAt,
          taskReference,
          providerId,
          toolName,
          actorId,
          attributes,
          scope,
          policyTags,
          sideEffecting,
          arguments,
          argumentsJson,
          summary,
          decision,
          approvalScope,
          policyBinding,
          providerGeneration);
    }

    Entry withPolicy(Map<String, String> scope, Map<String, String> attributes, String decidedAt) {
      return new Entry(
          requestId,
          createdAt,
          decidedAt,
          consumedAt,
          taskReference,
          providerId,
          toolName,
          actorId,
          attributes,
          scope,
          policyTags,
          sideEffecting,
          arguments,
          argumentsJson,
          summary,
          decision,
          approvalScope,
          policyBinding,
          providerGeneration);
    }
  }

  public record RequestSummary(
      String prompt,
      String effect,
      String argumentsPreview,
      String allowOnceDecision,
      String allowToolPolicy,
      String denyDecision,
      Map<String, String> scope,
      List<String> policyTags) {
    private static final int MAX_ARGUMENTS_PREVIEW = 1_000;

    public RequestSummary {
      scope = scope == null ? Map.of() : Map.copyOf(scope);
      policyTags = policyTags == null ? List.of() : List.copyOf(policyTags);
    }

    static RequestSummary from(
        String providerId,
        String toolName,
        String actorId,
        Map<String, String> scope,
        List<String> policyTags,
        boolean sideEffecting,
        String argumentsJson) {
      return from(
          providerId,
          toolName,
          actorId,
          scope,
          policyTags,
          sideEffecting,
          argumentsJson,
          null,
          null,
          PolicyBinding.UNKNOWN);
    }

    static RequestSummary from(
        String providerId,
        String toolName,
        String actorId,
        Map<String, String> scope,
        List<String> policyTags,
        boolean sideEffecting,
        String argumentsJson,
        String moduleId,
        String channel,
        PolicyBinding binding) {
      String effect = sideEffecting ? "side-effecting" : "read-only";
      String safeProviderId = providerId == null ? "unknown-provider" : providerId;
      String safeToolName = toolName == null ? "unknown-tool" : toolName;
      String safeActorId = actorId == null ? "unknown-actor" : actorId;
      String safeModuleId = moduleId == null || moduleId.isBlank() ? "unknown-module" : moduleId;
      String safeChannel = channel == null || channel.isBlank() ? "unknown-channel" : channel;
      boolean exact = binding == PolicyBinding.EXACT_INVOCATION;
      return new RequestSummary(
          "Zalava requests approval to run %s on provider %s from module %s for actor %s via %s."
              .formatted(safeToolName, safeProviderId, safeModuleId, safeActorId, safeChannel),
          effect,
          exact ? argumentsJson : preview(argumentsJson),
          "Allow this exact request once.",
          switch (binding) {
            case EXACT_INVOCATION ->
                "Allow this exact request in this conversation until revoked or the provider restarts.";
            case TOOL ->
                "Always allow actor %s to run tool %s on provider %s from module %s via %s without another prompt."
                    .formatted(
                        safeActorId, safeToolName, safeProviderId, safeModuleId, safeChannel);
            case UNKNOWN ->
                "The scope of this policy is unavailable; review its details before allowing it.";
          },
          "Deny this request and do not run the tool.",
          scope,
          policyTags);
    }

    private static String preview(String argumentsJson) {
      if (argumentsJson == null || argumentsJson.isBlank()) {
        return "{}";
      }
      String normalized = argumentsJson.replaceAll("\\s+", " ").trim();
      return normalized.length() <= MAX_ARGUMENTS_PREVIEW
          ? normalized
          : normalized.substring(0, MAX_ARGUMENTS_PREVIEW) + "...";
    }
  }

  public static final class NotFoundException extends RuntimeException {
    public NotFoundException(String requestId) {
      super("Zalava tool approval request not found: " + requestId);
    }
  }

  public static final class AlreadyDecidedException extends RuntimeException {
    public AlreadyDecidedException(String requestId) {
      super("Zalava tool approval request already decided: " + requestId);
    }
  }

  public static final class WrongScopeException extends RuntimeException {
    public WrongScopeException(String requestId) {
      super("Zalava tool approval request must be decided from its job: " + requestId);
    }
  }

  public static final class NotToolPolicyException extends RuntimeException {
    public NotToolPolicyException(String requestId) {
      super("Zalava tool approval request is not an active tool policy: " + requestId);
    }
  }

  public static final class PolicyNarrowingException extends RuntimeException {
    public PolicyNarrowingException(String requestId, String reason) {
      super("Zalava policy can only be narrowed: " + requestId + " (" + reason + ")");
    }
  }
}
