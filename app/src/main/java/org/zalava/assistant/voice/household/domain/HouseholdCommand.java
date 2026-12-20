package org.zalava.assistant.voice.household.domain;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Exact;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Rule;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Text;

/** Only an unambiguous complete configured phrase can select an operation. */
public record HouseholdCommand(Rule rule, Map<String, Object> arguments) {
  private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
  private static final Set<String> BARE_CONFIRMATIONS =
      Set.of(
          "si",
          "yes",
          "ok",
          "okay",
          "vale",
          "confirmo",
          "confirmar",
          "confirm",
          "aprueba",
          "aprobar",
          "approve");

  public static boolean isBareConfirmation(String transcript) {
    if (transcript == null) return false;
    return BARE_CONFIRMATIONS.contains(foldDiacritics(normalize(transcript)));
  }

  public static Optional<HouseholdCommand> resolve(HouseholdScope scope, String transcript) {
    if (scope.status() != HouseholdScope.Status.ACTIVE
        || transcript == null
        || transcript.length() > 512) return Optional.empty();
    String words = normalize(transcript);
    String foldedWords = foldDiacritics(words);
    HouseholdCommand selected = null;
    for (var rule : scope.rules()) {
      var match = match(rule, words, foldedWords);
      if (match.isEmpty()) continue;
      if (selected != null) return Optional.empty();
      selected = match.get();
    }
    return Optional.ofNullable(selected);
  }

  private static Optional<HouseholdCommand> match(Rule rule, String words, String foldedWords) {
    String phrase = normalize(rule.phrase());
    if (!phrase.contains(" ")) return Optional.empty();
    String foldedPhrase = foldDiacritics(phrase);
    var values = new HashMap<String, Object>();
    boolean suffix = false;
    for (var entry : rule.arguments().fields().entrySet()) {
      var field = entry.getValue();
      if (!field.required()) continue;
      if (field.rule() instanceof Exact fixed) values.put(entry.getKey(), fixed.value());
      else if (field.rule() instanceof Text text
          && !suffix
          && foldedWords.startsWith(foldedPhrase + " ")) {
        String item = suffixAfterPhraseWords(words, phrase);
        if (!text.matches(item)) return Optional.empty();
        values.put(entry.getKey(), item);
        suffix = true;
      } else return Optional.empty();
    }
    if (!suffix && !foldedWords.equals(foldedPhrase)) return Optional.empty();
    return Optional.of(new HouseholdCommand(rule, Map.copyOf(values)));
  }

  private static String suffixAfterPhraseWords(String words, String phrase) {
    int spacesToSkip = 1;
    for (int i = 0; i < phrase.length(); i++) {
      if (phrase.charAt(i) == ' ') spacesToSkip++;
    }
    int seen = 0;
    for (int i = 0; i < words.length(); i++) {
      if (words.charAt(i) == ' ' && ++seen == spacesToSkip) {
        return words.substring(i + 1);
      }
    }
    return "";
  }

  private static String foldDiacritics(String normalized) {
    if (normalized.isEmpty()) return "";
    return COMBINING_MARKS
        .matcher(Normalizer.normalize(normalized, Normalizer.Form.NFD))
        .replaceAll("");
  }

  public static String normalize(String value) {
    if (value == null) return "";
    return Normalizer.normalize(value, Normalizer.Form.NFC)
        .strip()
        .toLowerCase(Locale.ROOT)
        .replaceFirst("^[¡¿.,!?]+", "")
        .replaceFirst("[¡¿.,!?]+$", "")
        .replaceAll(",\\s*", " ")
        .replaceAll("(?U)\\s+", " ")
        .strip();
  }
}
