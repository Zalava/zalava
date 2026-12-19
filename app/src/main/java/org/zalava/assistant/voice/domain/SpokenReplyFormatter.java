package org.zalava.assistant.voice.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Formats assistant replies into concise speech while preserving the complete Markdown and tool
 * evidence in Chat UI.
 */
public final class SpokenReplyFormatter {
  private static final String NON_SPEAKABLE_FALLBACK = "See the response details on the screen.";
  private static final String NON_SPEAKABLE_FALLBACK_ES =
      "Consulta los detalles de la respuesta en pantalla.";

  private static final Pattern FENCED_CODE_BLOCK =
      Pattern.compile("```[^\\n]*\\n[\\s\\S]*?```|```[\\s\\S]*?```");
  private static final Pattern JSON_KEY_VALUE = Pattern.compile("\"[^\"]+\"\\s*:");
  private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[([^\\]]+)]\\(([^)]+)\\)");
  private static final Pattern RAW_URL = Pattern.compile("https?://\\S+");
  private static final Pattern MARKDOWN_HEADING = Pattern.compile("(?m)^#{1,6}\\s+");
  private static final Pattern MARKDOWN_BLOCKQUOTE = Pattern.compile("(?m)^[ \\t]*>+\\s?");
  private static final Pattern MARKDOWN_LIST_PREFIX =
      Pattern.compile("(?m)^[ \\t]*(?:[-*+]|\\d+[.)])\\s+");
  private static final Pattern INLINE_CODE = Pattern.compile("`([^`]*)`");
  private static final Pattern MARKDOWN_EMPHASIS = Pattern.compile("(\\*\\*|__|\\*|_|~~)");
  private static final Pattern UUID_PATTERN =
      Pattern.compile(
          "\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b");
  private static final Pattern TECHNICAL_ENTITY_ID =
      Pattern.compile(
          "\\b(?:[a-z][a-z0-9_]*_[a-z0-9_]*\\.[a-z0-9_]+"
              + "|[a-z][a-z0-9_]*\\.[a-z0-9_]*_[a-z0-9_]*"
              + "|(?:light|switch|sensor|binary_sensor|media_player|climate|cover|fan|lock"
              + "|vacuum|scene|script|automation|button|number|select|update|todo)\\.[a-z0-9_]+)\\b");
  private static final Pattern EMPTY_BRACKETS =
      Pattern.compile("\\(\\s*[,;:/-]*\\s*\\)|\\[\\s*[,;:/-]*\\s*]");
  private static final Pattern SPACE_BEFORE_PUNCTUATION = Pattern.compile("\\s+([.,;:!?])");
  private static final Pattern REPEATED_PUNCTUATION = Pattern.compile("([.,;!?]){2,}");
  private static final Pattern HORIZONTAL_WHITESPACE = Pattern.compile("[ \\t\\x0B\\f\\r]+");

  private SpokenReplyFormatter() {}

  public static String format(String replyText, int maxChars) {
    return format(replyText, maxChars, "en");
  }

  public static String format(String replyText, int maxChars, String language) {
    if (maxChars < 40) {
      throw new IllegalArgumentException("maxChars must be at least 40");
    }
    if (replyText == null || replyText.isBlank()) {
      return "";
    }

    String cleaned = FENCED_CODE_BLOCK.matcher(replyText).replaceAll("\n");
    cleaned = stripJsonAndTables(cleaned);
    cleaned = MARKDOWN_LINK.matcher(cleaned).replaceAll("$1");
    cleaned = RAW_URL.matcher(cleaned).replaceAll("");
    cleaned = MARKDOWN_HEADING.matcher(cleaned).replaceAll("");
    cleaned = MARKDOWN_BLOCKQUOTE.matcher(cleaned).replaceAll("");
    cleaned = MARKDOWN_LIST_PREFIX.matcher(cleaned).replaceAll("");
    cleaned = INLINE_CODE.matcher(cleaned).replaceAll("$1");
    cleaned = UUID_PATTERN.matcher(cleaned).replaceAll("");
    cleaned = TECHNICAL_ENTITY_ID.matcher(cleaned).replaceAll("");
    cleaned = MARKDOWN_EMPHASIS.matcher(cleaned).replaceAll("");
    cleaned = EMPTY_BRACKETS.matcher(cleaned).replaceAll("");

    String normalized = collapseIntoSentences(cleaned);
    if (normalized.isBlank()) {
      return truncateCleanly(nonSpeakableFallback(language), maxChars);
    }
    return truncateCleanly(normalized, maxChars);
  }

  private static String nonSpeakableFallback(String language) {
    if (language != null
        && ("es".equalsIgnoreCase(language.strip())
            || language.strip().toLowerCase(Locale.ROOT).startsWith("es-"))) {
      return NON_SPEAKABLE_FALLBACK_ES;
    }
    return NON_SPEAKABLE_FALLBACK;
  }

  private static String stripJsonAndTables(String text) {
    String withoutInlineJson = stripBalancedJsonSegments(text);
    List<String> keptLines = new ArrayList<>();
    for (String line : withoutInlineJson.split("\\R", -1)) {
      String trimmed = line.trim();
      if (trimmed.isEmpty()) {
        keptLines.add("");
        continue;
      }
      if (trimmed.startsWith("|")) {
        continue;
      }
      if ((trimmed.startsWith("{") || trimmed.startsWith("["))
          && JSON_KEY_VALUE.matcher(trimmed).find()) {
        continue;
      }
      keptLines.add(line);
    }
    return String.join("\n", keptLines);
  }

  private static String stripBalancedJsonSegments(String input) {
    StringBuilder out = new StringBuilder(input.length());
    int index = 0;
    while (index < input.length()) {
      char current = input.charAt(index);
      if (current == '{' || current == '[') {
        int end = findBalancedEnd(input, index, current, current == '{' ? '}' : ']');
        if (end > index) {
          String candidate = input.substring(index, end + 1);
          if (JSON_KEY_VALUE.matcher(candidate).find()) {
            out.append(' ');
            index = end + 1;
            continue;
          }
        }
      }
      out.append(current);
      index++;
    }
    return out.toString();
  }

  private static int findBalancedEnd(String input, int start, char open, char close) {
    int depth = 0;
    boolean inString = false;
    boolean escaped = false;
    for (int index = start; index < input.length(); index++) {
      char ch = input.charAt(index);
      if (escaped) {
        escaped = false;
        continue;
      }
      if (inString) {
        if (ch == '\\') {
          escaped = true;
        } else if (ch == '"') {
          inString = false;
        }
        continue;
      }
      if (ch == '"') {
        inString = true;
      } else if (ch == open) {
        depth++;
      } else if (ch == close) {
        depth--;
        if (depth == 0) {
          return index;
        }
      }
    }
    return -1;
  }

  private static String collapseIntoSentences(String text) {
    StringBuilder combined = new StringBuilder();
    for (String rawLine : text.split("\\R")) {
      String line = HORIZONTAL_WHITESPACE.matcher(rawLine).replaceAll(" ").trim();
      line = SPACE_BEFORE_PUNCTUATION.matcher(line).replaceAll("$1");
      line = REPEATED_PUNCTUATION.matcher(line).replaceAll("$1");
      if (line.isEmpty() || line.equals(".") || line.equals(",")) {
        continue;
      }
      if (combined.length() > 0) {
        char lastChar = combined.charAt(combined.length() - 1);
        if (".!?…:".indexOf(lastChar) < 0) {
          combined.append('.');
        }
        combined.append(' ');
      }
      combined.append(line);
    }
    String result = combined.toString().trim();
    result = SPACE_BEFORE_PUNCTUATION.matcher(result).replaceAll("$1");
    Matcher matcher = REPEATED_PUNCTUATION.matcher(result);
    return matcher.replaceAll("$1").trim();
  }

  private static String truncateCleanly(String text, int maxChars) {
    if (text.length() <= maxChars) {
      return text;
    }
    String window = text.substring(0, maxChars + 1);
    int sentenceEnd =
        Math.max(
            window.lastIndexOf(". "), Math.max(window.lastIndexOf("! "), window.lastIndexOf("? ")));
    if (sentenceEnd >= maxChars / 3) {
      return window.substring(0, sentenceEnd + 1).trim();
    }
    int limit = Math.max(1, maxChars - 1);
    String clipped = text.substring(0, limit);
    int wordBreak = clipped.lastIndexOf(' ');
    if (wordBreak > maxChars / 2) {
      clipped = clipped.substring(0, wordBreak);
    }
    return clipped.replaceFirst("[\\s,;:-]+$", "") + "…";
  }
}
