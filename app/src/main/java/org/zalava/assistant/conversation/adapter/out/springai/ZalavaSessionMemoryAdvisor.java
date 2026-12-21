package org.zalava.assistant.conversation.adapter.out.springai;

import io.micrometer.context.ContextSnapshot;
import io.micrometer.context.ContextSnapshotFactory;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClientMessageAggregator;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.client.advisor.api.MemoryAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.EventQuery;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.ai.session.compaction.CompactionResult;
import org.springframework.ai.session.compaction.CompactionStrategy;
import org.springframework.ai.session.compaction.CompactionTrigger;
import org.springframework.util.Assert;
import org.zalava.assistant.agent.AgentRunContext;
import org.zalava.assistant.agent.application.port.out.AgentModelInput;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;

/**
 * Thin Zalava wrapper around Spring AI's {@link SessionMemoryAdvisor} that preserves full session
 * prompt assembly, read-time windowing, and streaming aggregation while persisting Zalava's
 * authored user input ({@link AgentModelInput}) and assistant run correlation ({@link
 * AgentRunContext}). Runs outer to {@link ToolCallingAdvisor} by default so Spring AI retains
 * in-turn tool-call history across multi-round tool loops.
 */
public final class ZalavaSessionMemoryAdvisor implements BaseAdvisor, MemoryAdvisor {

  /**
   * Runs outer to {@link ToolCallingAdvisor} so Spring AI keeps internal in-turn tool conversation
   * history enabled while {@link ZalavaSessionRepository} persists only user-facing turns once per
   * turn.
   */
  public static final int DEFAULT_ORDER = ToolCallingAdvisor.DEFAULT_ORDER - 100;

  public static final int DEFAULT_MAX_MESSAGES = 20;

  private static final ContextSnapshotFactory CONTEXT_SNAPSHOTS =
      ContextSnapshotFactory.builder().build();

  private static final ScopedValue<AgentModelInput> PENDING_INPUT = ScopedValue.newInstance();
  private static final ScopedValue<String> PENDING_RUN_ID = ScopedValue.newInstance();

  private final SessionMemoryAdvisor delegate;

  private ZalavaSessionMemoryAdvisor(SessionMemoryAdvisor delegate) {
    this.delegate = delegate;
  }

  @Override
  public int getOrder() {
    return delegate.getOrder();
  }

  @Override
  public Scheduler getScheduler() {
    return delegate.getScheduler();
  }

  @Override
  public ChatClientRequest before(ChatClientRequest request, AdvisorChain advisorChain) {
    if (request.context().get(AgentModelInput.ADVISOR_KEY) instanceof AgentModelInput input) {
      return ScopedValue.where(PENDING_INPUT, input)
          .call(() -> delegate.before(request, advisorChain));
    }
    return delegate.before(request, advisorChain);
  }

  @Override
  public ChatClientResponse after(ChatClientResponse response, AdvisorChain advisorChain) {
    if (response.context().get(AgentRunContext.KEY) instanceof String runId) {
      return ScopedValue.where(PENDING_RUN_ID, runId)
          .call(() -> delegate.after(response, advisorChain));
    }
    return delegate.after(response, advisorChain);
  }

  @Override
  public Flux<ChatClientResponse> adviseStream(
      ChatClientRequest request, StreamAdvisorChain streamAdvisorChain) {
    return Flux.deferContextual(
        contextView -> {
          ContextSnapshot snapshot = CONTEXT_SNAPSHOTS.captureAll(contextView);
          return Mono.just(request)
              .publishOn(getScheduler())
              .map(
                  req -> {
                    try (ContextSnapshot.Scope ignored = snapshot.setThreadLocals()) {
                      return this.before(req, streamAdvisorChain);
                    }
                  })
              .flatMapMany(streamAdvisorChain::nextStream)
              .transform(
                  flux ->
                      new ChatClientMessageAggregator()
                          .aggregateChatClientResponse(
                              flux,
                              response -> {
                                try (ContextSnapshot.Scope ignored = snapshot.setThreadLocals()) {
                                  this.after(response, streamAdvisorChain);
                                }
                              }));
        });
  }

  public static Builder builder(SessionService sessionService) {
    return new Builder(sessionService);
  }

  public static final class Builder {

    private final SessionService sessionService;
    private int order = DEFAULT_ORDER;
    private Scheduler scheduler = BaseAdvisor.DEFAULT_SCHEDULER;
    private EventFilter eventFilter = EventFilter.lastN(DEFAULT_MAX_MESSAGES);

    private Builder(SessionService sessionService) {
      Assert.notNull(sessionService, "sessionService cannot be null");
      this.sessionService = sessionService;
    }

    public Builder order(int order) {
      this.order = order;
      return this;
    }

    public Builder scheduler(Scheduler scheduler) {
      Assert.notNull(scheduler, "scheduler cannot be null");
      this.scheduler = scheduler;
      return this;
    }

    public Builder maxMessages(int maxMessages) {
      Assert.isTrue(maxMessages > 0, "maxMessages must be greater than 0");
      this.eventFilter = EventFilter.lastN(maxMessages);
      return this;
    }

    public Builder eventFilter(EventFilter eventFilter) {
      Assert.notNull(eventFilter, "eventFilter cannot be null");
      this.eventFilter = eventFilter;
      return this;
    }

    public ZalavaSessionMemoryAdvisor build() {
      SessionMemoryAdvisor delegate =
          SessionMemoryAdvisor.builder(new MetadataEnrichingSessionService(sessionService))
              .order(order)
              .scheduler(scheduler)
              .eventFilter(eventFilter)
              .build();
      return new ZalavaSessionMemoryAdvisor(delegate);
    }
  }

  private static final class MetadataEnrichingSessionService implements SessionService {

    private final SessionService delegate;

    private MetadataEnrichingSessionService(SessionService delegate) {
      this.delegate = delegate;
    }

    @Override
    public Session create(CreateSessionRequest request) {
      return delegate.create(request);
    }

    @Override
    public Session findOrCreate(CreateSessionRequest request) {
      return delegate.findOrCreate(request);
    }

    @Override
    public Session findById(String sessionId) {
      return delegate.findById(sessionId);
    }

    @Override
    public List<Session> findByMetadata(String name, String value) {
      return delegate.findByMetadata(name, value);
    }

    @Override
    public void delete(String sessionId) {
      delegate.delete(sessionId);
    }

    @Override
    public int deleteExpiredSessions(Instant now) {
      return delegate.deleteExpiredSessions(now);
    }

    @Override
    public void appendEvent(SessionEvent event) {
      delegate.appendEvent(enrich(event));
    }

    @Override
    public boolean appendEvents(String sessionId, List<SessionEvent> events, long expectedVersion) {
      return delegate.appendEvents(sessionId, events, expectedVersion);
    }

    @Override
    public long getEventVersion(String sessionId) {
      return delegate.getEventVersion(sessionId);
    }

    @Override
    public List<SessionEvent> getEvents(String sessionId, EventFilter filter) {
      return delegate.getEvents(sessionId, filter);
    }

    @Override
    public List<SessionEvent> searchEvents(String sessionId, EventQuery query) {
      return delegate.searchEvents(sessionId, query);
    }

    @Override
    public CompactionResult compact(
        String sessionId, CompactionTrigger trigger, CompactionStrategy strategy) {
      return delegate.compact(sessionId, trigger, strategy);
    }

    private static SessionEvent enrich(SessionEvent event) {
      if (!event.hasMessage()) {
        return event;
      }
      Message message = event.getMessage();
      if (message instanceof UserMessage && PENDING_INPUT.isBound()) {
        AgentModelInput input = PENDING_INPUT.get();
        Message authored =
            input.attachmentNames().isEmpty()
                ? new UserMessage(input.authoredText())
                : UserMessage.builder()
                    .text(input.authoredText())
                    .metadata(Map.of("zalava.attachmentNames", input.attachmentNames()))
                    .build();
        return withMessage(event, authored);
      }
      if (message instanceof AssistantMessage output && PENDING_RUN_ID.isBound()) {
        Map<String, Object> metadata = new LinkedHashMap<>(output.getMetadata());
        metadata.put(AgentRunContext.KEY, PENDING_RUN_ID.get());
        AssistantMessage enriched =
            AssistantMessage.builder()
                .content(output.getText())
                .properties(metadata)
                .toolCalls(output.getToolCalls())
                .build();
        return withMessage(event, enriched);
      }
      return event;
    }

    private static SessionEvent withMessage(SessionEvent event, Message replacement) {
      return SessionEvent.builder()
          .id(event.getId())
          .sessionId(event.getSessionId())
          .timestamp(event.getTimestamp())
          .type(event.getType())
          .message(replacement)
          .metadata(event.getMetadata())
          .build();
    }
  }
}
