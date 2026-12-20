package org.zalava.capabilities.discovery.adapter.out.springai;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.ai.tool.toolsearch.ToolReference;
import org.springframework.core.ParameterizedTypeReference;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.capabilities.operation.adapter.in.agent.ZalavaProviderToolInvoker;
import org.zalava.capabilities.operation.application.port.out.ProviderCatalog;
import tools.jackson.databind.ObjectMapper;

public final class ZalavaToolCallbackCatalog
    implements org.zalava.capabilities.discovery.application.port.in.RegisteredToolCallbacks<
        ToolCallback> {
  @Override
  public List<ToolCallback> callbacks() {
    return entries().stream().map(Entry::callback).toList();
  }

  @Override
  public boolean sameCallback(Object first, Object second) {
    return first instanceof ToolCallback left
        && second instanceof ToolCallback right
        && left.getToolDefinition().name().equals(right.getToolDefinition().name());
  }

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ParameterizedTypeReference<Map<String, Object>> ARGUMENTS_TYPE =
      new ParameterizedTypeReference<>() {};
  private static final Pattern WHITESPACE_CONTROL = Pattern.compile("[\\r\\n\\t]+");
  private static final Pattern CONTROL_CHARS = Pattern.compile("\\p{Cntrl}+");
  private static final Pattern MULTI_SPACE = Pattern.compile(" +");

  private final ProviderCatalog providerCatalog;
  private final ZalavaProviderToolInvoker invoker;
  private final BiPredicate<ZalavaProvider, ZalavaToolDescriptor> allowed;
  private final ConcurrentHashMap<EntryKey, Entry> entryCache = new ConcurrentHashMap<>();

  private record EntryKey(ProviderDescriptor provider, ZalavaToolDescriptor tool) {}

  public ZalavaToolCallbackCatalog(
      ProviderCatalog providerCatalog, ZalavaProviderToolInvoker invoker) {
    this(providerCatalog, invoker, (provider, tool) -> true);
  }

  public ZalavaToolCallbackCatalog(
      ProviderCatalog providerCatalog,
      ZalavaProviderToolInvoker invoker,
      BiPredicate<ZalavaProvider, ZalavaToolDescriptor> allowed) {
    this.allowed = allowed;
    this.providerCatalog = providerCatalog;
    this.invoker = invoker;
  }

  @Override
  public List<ProviderGuidance> providerGuidance() {
    return providerCatalog.providers().stream()
        .filter(ZalavaToolCallbackCatalog::supportsZalavaNativeTools)
        .filter(
            provider ->
                provider.listTools().stream().anyMatch(tool -> allowed.test(provider, tool)))
        .flatMap(
            provider -> {
              Optional<String> raw = provider.usageGuidance();
              if (raw == null || raw.isEmpty()) {
                return Stream.empty();
              }
              String sanitized = sanitizeGuidance(raw.get());
              if (sanitized.isEmpty()) {
                return Stream.empty();
              }
              ProviderDescriptor descriptor = provider.descriptor();
              return Stream.of(
                  new ProviderGuidance(
                      descriptor.providerId(), descriptor.displayName(), sanitized));
            })
        .sorted(Comparator.comparing(ProviderGuidance::providerId))
        .toList();
  }

  private static String sanitizeGuidance(String raw) {
    if (raw == null || raw.isBlank()) {
      return "";
    }
    String normalized =
        MULTI_SPACE
            .matcher(
                CONTROL_CHARS
                    .matcher(WHITESPACE_CONTROL.matcher(raw).replaceAll(" "))
                    .replaceAll(""))
            .replaceAll(" ")
            .strip();
    return normalized.length() <= ZalavaProvider.MAX_USAGE_GUIDANCE_CHARS
        ? normalized
        : normalized.substring(0, ZalavaProvider.MAX_USAGE_GUIDANCE_CHARS).strip();
  }

  public List<Entry> entries() {
    return providerCatalog.providers().stream()
        .filter(ZalavaToolCallbackCatalog::supportsZalavaNativeTools)
        .flatMap(
            provider ->
                provider.listTools().stream()
                    .filter(tool -> allowed.test(provider, tool))
                    .map(
                        tool ->
                            entryCache.computeIfAbsent(
                                new EntryKey(provider.descriptor(), tool),
                                key -> entry(key.provider(), key.tool(), invoker))))
        .toList();
  }

  public ToolCallback callback(String providerId, String toolName) {
    return entries().stream()
        .filter(entry -> entry.providerId().equals(providerId) && entry.toolName().equals(toolName))
        .map(Entry::callback)
        .findFirst()
        .orElseThrow(
            () ->
                new NoSuchElementException(
                    "Zalava tool callback not found: " + providerId + "/" + toolName));
  }

  private static boolean supportsZalavaNativeTools(ZalavaProvider provider) {
    return provider.capabilities().supportsTools();
  }

  private static Entry entry(
      ProviderDescriptor provider, ZalavaToolDescriptor tool, ZalavaProviderToolInvoker invoker) {
    String callbackName = ZalavaToolCallbackNames.forTool(provider.providerId(), tool.name());
    ToolCallback callback =
        FunctionToolCallback.<Map<String, Object>, Object>builder(
                callbackName,
                (arguments, context) ->
                    invoker.invoke(
                        provider.providerId(), tool.name(), json(arguments), "spring-ai-callback"))
            .description(provider.displayName() + ": " + tool.description())
            .inputType(ARGUMENTS_TYPE)
            .inputSchema(json(tool.inputSchema()))
            .toolCallResultConverter((result, returnType) -> json(result))
            .build();
    ToolReference reference = ZalavaToolReferences.from(provider, tool);
    return new Entry(provider.providerId(), tool.name(), callback, reference);
  }

  private static String json(Object value) {
    try {
      return JSON.writeValueAsString(value);
    } catch (Exception ex) {
      throw new IllegalStateException("Unable to serialize Zalava tool callback value", ex);
    }
  }

  public record Entry(
      String providerId, String toolName, ToolCallback callback, ToolReference reference) {}
}
