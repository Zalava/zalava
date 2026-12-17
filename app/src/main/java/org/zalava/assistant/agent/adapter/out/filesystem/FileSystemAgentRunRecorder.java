package org.zalava.assistant.agent.adapter.out.filesystem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.zalava.assistant.agent.application.port.out.ActorRunStore;
import org.zalava.assistant.agent.application.port.out.AgentRunStore;
import org.zalava.assistant.agent.domain.AgentRun;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.platform.storage.private_state.ActorScopedPaths;
import org.zalava.platform.storage.yaml.YamlDocument;
import org.zalava.platform.storage.yaml.YamlParser;

@Component
public class FileSystemAgentRunRecorder implements AgentRunStore, ActorRunStore {

  private final Path recordsDir;
  private final ActorScopedPaths actorPaths;
  private final Map<Path, CachedDirectory> directoryCache = new HashMap<>();

  private record CachedDirectory(FileTime lastModified, int fileCount, List<AgentRun> runs) {}

  public FileSystemAgentRunRecorder(@Value("${agent.workspace:Unknown}") Resource workspaceDir)
      throws IOException {
    this.recordsDir = workspaceDir.getFilePath().resolve("agent-runs");
    this.actorPaths = new ActorScopedPaths(workspaceDir.getFilePath());
  }

  @Override
  public synchronized void record(AgentRun record) {
    Path file = ensureDirectory(recordsDir).resolve(fileName(record));
    try {
      Files.writeString(
          file,
          YamlParser.serialize(new YamlDocument(frontmatter(record), null)),
          StandardOpenOption.CREATE,
          StandardOpenOption.TRUNCATE_EXISTING);
      directoryCache.remove(recordsDir);
    } catch (IOException ex) {
      throw new RuntimeException("Failed to save agent run record: " + record.id(), ex);
    }
  }

  @Override
  public synchronized List<AgentRun> recent() {
    return recent(recordsDir);
  }

  @Override
  public synchronized void record(Actor actor, AgentRun record) {
    Path directory = actorPaths.directory(actor, "agent-runs");
    Path file = actorPaths.file(actor, "agent-runs", fileName(record));
    write(file, record);
    directoryCache.remove(directory);
  }

  @Override
  public synchronized List<AgentRun> recent(Actor actor) {
    return recent(actorPaths.directory(actor, "agent-runs"));
  }

  private static final String KEY_INPUT_CHARACTERS = "inputCharacters";
  private static final String KEY_OUTPUT_CHARACTERS = "outputCharacters";
  private static final String KEY_INPUT_TOKENS = "inputTokens";
  private static final String KEY_OUTPUT_TOKENS = "outputTokens";
  private static final String KEY_TOTAL_TOKENS = "totalTokens";
  private static final String KEY_MODEL = "model";
  private static final String KEY_PROVIDER = "provider";

  private List<AgentRun> recent(Path directory) {
    if (!Files.exists(directory)) {
      directoryCache.remove(directory);
      return List.of();
    }
    try {
      FileTime lastModified = Files.getLastModifiedTime(directory);
      List<Path> yamlFiles;
      try (Stream<Path> files = Files.list(directory)) {
        yamlFiles =
            files
                .filter(Files::isRegularFile)
                .filter(path -> path.getFileName().toString().endsWith(".yaml"))
                .toList();
      }
      CachedDirectory cached = directoryCache.get(directory);
      if (cached != null
          && cached.fileCount() == yamlFiles.size()
          && cached.lastModified().equals(lastModified)) {
        return cached.runs();
      }
      List<AgentRun> runs =
          yamlFiles.stream()
              .map(FileSystemAgentRunRecorder::readRecord)
              .flatMap(Optional::stream)
              .sorted(Comparator.comparing(AgentRun::startedAt).thenComparing(AgentRun::id))
              .toList();
      directoryCache.put(directory, new CachedDirectory(lastModified, yamlFiles.size(), runs));
      return runs;
    } catch (IOException ex) {
      throw new RuntimeException("Failed to list agent run records", ex);
    }
  }

  private static void write(Path file, AgentRun record) {
    try {
      Files.writeString(
          file,
          YamlParser.serialize(new YamlDocument(frontmatter(record), null)),
          StandardOpenOption.CREATE,
          StandardOpenOption.TRUNCATE_EXISTING);
    } catch (IOException ex) {
      throw new RuntimeException("Failed to save agent run record: " + record.id(), ex);
    }
  }

  private static Optional<AgentRun> readRecord(Path file) {
    try {
      Map<String, String> fm = YamlParser.parse(Files.readString(file)).frontmatter();
      return Optional.of(
          new AgentRun(
              required(fm, "id"),
              fm.getOrDefault("conversationId", ""),
              AgentRun.PromptType.valueOf(required(fm, "promptType")),
              decode(fm.get("promptPreview")),
              Integer.parseInt(required(fm, "selectedToolCount")),
              Integer.parseInt(fm.getOrDefault("contextSourceCount", "0")),
              Integer.parseInt(fm.getOrDefault("contextCharacterBudget", "0")),
              Integer.parseInt(fm.getOrDefault("contextCharactersUsed", "0")),
              contextSourceMetrics(fm),
              Instant.parse(required(fm, "startedAt")),
              Instant.parse(required(fm, "completedAt")),
              Long.parseLong(required(fm, "durationMillis")),
              AgentRun.Status.valueOf(required(fm, "status")),
              decode(fm.get("resultPreview")),
              decode(fm.get("errorPreview")),
              Integer.parseInt(fm.getOrDefault("structuredAttemptCount", "0")),
              AgentRun.StructuredFailureCategory.valueOf(
                  fm.getOrDefault(
                      "structuredFailureCategory", AgentRun.StructuredFailureCategory.NONE.name())),
              new AgentRun.UsageMetrics(
                  optionalInt(fm, KEY_INPUT_CHARACTERS),
                  optionalInt(fm, KEY_OUTPUT_CHARACTERS),
                  optionalInt(fm, KEY_INPUT_TOKENS),
                  optionalInt(fm, KEY_OUTPUT_TOKENS),
                  optionalInt(fm, KEY_TOTAL_TOKENS),
                  decode(fm.get(KEY_MODEL)),
                  decode(fm.get(KEY_PROVIDER)))));
    } catch (RuntimeException | IOException ex) {
      return Optional.empty();
    }
  }

  private static Map<String, String> frontmatter(AgentRun record) {
    Map<String, String> fm = new LinkedHashMap<>();
    fm.put("id", record.id());
    fm.put("conversationId", record.conversationId());
    fm.put("promptType", record.promptType().name());
    fm.put("promptPreview", encode(record.promptPreview()));
    fm.put("selectedToolCount", Integer.toString(record.selectedToolCount()));
    fm.put("contextSourceCount", Integer.toString(record.contextSourceCount()));
    fm.put("contextCharacterBudget", Integer.toString(record.contextCharacterBudget()));
    fm.put("contextCharactersUsed", Integer.toString(record.contextCharactersUsed()));
    for (int i = 0; i < record.contextSourceMetrics().size(); i++) {
      AgentRun.ContextSourceMetric metric = record.contextSourceMetrics().get(i);
      String prefix = "contextSourceMetric." + i + ".";
      fm.put(prefix + "sourceType", metric.sourceType());
      fm.put(prefix + "charactersAvailable", Integer.toString(metric.charactersAvailable()));
      fm.put(prefix + "charactersUsed", Integer.toString(metric.charactersUsed()));
    }
    fm.put("startedAt", record.startedAt().toString());
    fm.put("completedAt", record.completedAt().toString());
    fm.put("durationMillis", Long.toString(record.durationMillis()));
    fm.put("status", record.status().name());
    fm.put("resultPreview", encode(record.resultPreview()));
    fm.put("errorPreview", encode(record.errorPreview()));
    fm.put("structuredAttemptCount", Integer.toString(record.structuredAttemptCount()));
    fm.put("structuredFailureCategory", record.structuredFailureCategory().name());
    putOptionalInt(fm, KEY_INPUT_CHARACTERS, record.usage().inputCharacters());
    putOptionalInt(fm, KEY_OUTPUT_CHARACTERS, record.usage().outputCharacters());
    putOptionalInt(fm, KEY_INPUT_TOKENS, record.usage().inputTokens());
    putOptionalInt(fm, KEY_OUTPUT_TOKENS, record.usage().outputTokens());
    putOptionalInt(fm, KEY_TOTAL_TOKENS, record.usage().totalTokens());
    if (record.usage().model() != null) fm.put(KEY_MODEL, encode(record.usage().model()));
    if (record.usage().provider() != null) fm.put(KEY_PROVIDER, encode(record.usage().provider()));
    return fm;
  }

  private static void putOptionalInt(Map<String, String> fm, String key, Integer value) {
    if (value != null) fm.put(key, Integer.toString(value));
  }

  private static Integer optionalInt(Map<String, String> fm, String key) {
    String raw = fm.get(key);
    return raw == null || raw.isBlank() ? null : Integer.valueOf(raw);
  }

  private static String fileName(AgentRun record) {
    String started = record.startedAt().toString().replace(":", "").replace(".", "-");
    return started + "-" + sanitize(record.id()) + ".yaml";
  }

  private static String sanitize(String value) {
    return value.replaceAll("[^a-zA-Z0-9._-]", "_");
  }

  private static String encode(String value) {
    if (value == null) {
      return "";
    }
    return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
  }

  private static String decode(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
  }

  private static List<AgentRun.ContextSourceMetric> contextSourceMetrics(Map<String, String> fm) {
    int count = Integer.parseInt(fm.getOrDefault("contextSourceCount", "0"));
    return IntStream.range(0, count)
        .mapToObj(
            index -> {
              String prefix = "contextSourceMetric." + index + ".";
              return new AgentRun.ContextSourceMetric(
                  required(fm, prefix + "sourceType"),
                  Integer.parseInt(required(fm, prefix + "charactersAvailable")),
                  Integer.parseInt(required(fm, prefix + "charactersUsed")));
            })
        .toList();
  }

  private static String required(Map<String, String> fm, String key) {
    String value = fm.get(key);
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("Missing agent run record field: " + key);
    }
    return value;
  }

  private static Path ensureDirectory(Path dir) {
    try {
      Files.createDirectories(dir);
      return dir;
    } catch (IOException ex) {
      throw new RuntimeException("Failed to create directory: " + dir, ex);
    }
  }
}
