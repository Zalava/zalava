package org.zalava.assistant.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * Shared persisted primary language preference for workspace prompts, speech recognition, and TTS.
 */
@Component
public final class WorkspaceLanguageSettings {
  public static final String DEFAULT_LANGUAGE = "en";
  private static final String FILE_NAME = "workspace-language.txt";
  private static final Pattern TAG_PATTERN =
      Pattern.compile("^([a-zA-Z]{2})(?:[-_]([a-zA-Z]{2}))?$");
  private static final List<LanguageChoice> CHOICES =
      List.of(
          new LanguageChoice("en", "English"),
          new LanguageChoice("es", "Español"),
          new LanguageChoice("fr", "Français"),
          new LanguageChoice("de", "Deutsch"),
          new LanguageChoice("it", "Italiano"),
          new LanguageChoice("pt", "Português"));

  private final Resource workspace;

  public WorkspaceLanguageSettings(@Value("${agent.workspace}") Resource workspace) {
    this.workspace = workspace;
  }

  public record LanguageChoice(String code, String label) {}

  public String current() {
    try {
      Resource file = workspace.createRelative(FILE_NAME);
      if (file.exists()) {
        String text = file.getContentAsString(StandardCharsets.UTF_8);
        if (!text.isBlank()) {
          return normalize(text);
        }
      }
      return DEFAULT_LANGUAGE;
    } catch (IOException | IllegalArgumentException exception) {
      return DEFAULT_LANGUAGE;
    }
  }

  public boolean customized() {
    return !current().equals(DEFAULT_LANGUAGE);
  }

  public List<LanguageChoice> choices() {
    return CHOICES;
  }

  public void save(String languageTag) {
    String normalized = normalize(languageTag);
    try {
      Path path = workspace.createRelative(FILE_NAME).getFilePath();
      if (path.getParent() != null) {
        Files.createDirectories(path.getParent());
      }
      Files.writeString(path, normalized + System.lineSeparator(), StandardCharsets.UTF_8);
    } catch (IOException exception) {
      throw new IllegalStateException("Unable to update primary language", exception);
    }
  }

  public void reset() {
    try {
      Path path = workspace.createRelative(FILE_NAME).getFilePath();
      Files.deleteIfExists(path);
    } catch (IOException exception) {
      throw new IllegalStateException("Unable to reset primary language", exception);
    }
  }

  public static String normalize(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException("Choose a valid language code (for example, en or es).");
    }
    Matcher matcher = TAG_PATTERN.matcher(raw.strip());
    if (!matcher.matches()) {
      throw new IllegalArgumentException("Choose a valid language code (for example, en or es).");
    }
    String language = matcher.group(1).toLowerCase(Locale.ROOT);
    String region = matcher.group(2);
    return region == null ? language : language + "-" + region.toUpperCase(Locale.ROOT);
  }
}
