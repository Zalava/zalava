package org.zalava.assistant.voice.household.domain;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Exact;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Rule;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Text;

/** Only an unambiguous complete configured phrase can select an operation. */
public record HouseholdCommand(Rule rule, Map<String, Object> arguments) {
  public static Optional<HouseholdCommand> resolve(HouseholdScope scope, String transcript) {
    if (scope.status() != HouseholdScope.Status.ACTIVE
        || transcript == null
        || transcript.length() > 512) return Optional.empty();
    String words = normalize(transcript);
    HouseholdCommand selected = null;
    for (var rule : scope.rules()) {
      var match = match(rule, words);
      if (match.isEmpty()) continue;
      if (selected != null) return Optional.empty();
      selected = match.get();
    }
    return Optional.ofNullable(selected);
  }

  private static Optional<HouseholdCommand> match(Rule rule, String words) {
    String phrase = normalize(rule.phrase());
    if (!phrase.contains(" ")) return Optional.empty();
    var values = new HashMap<String, Object>();
    boolean suffix = false;
    for (var entry : rule.arguments().fields().entrySet()) {
      var field = entry.getValue();
      if (!field.required()) continue;
      if (field.rule() instanceof Exact fixed) values.put(entry.getKey(), fixed.value());
      else if (field.rule() instanceof Text text && !suffix && words.startsWith(phrase + " ")) {
        String item = words.substring(phrase.length() + 1);
        if (!text.matches(item)) return Optional.empty();
        values.put(entry.getKey(), item);
        suffix = true;
      } else return Optional.empty();
    }
    if (!suffix && !words.equals(phrase)) return Optional.empty();
    return Optional.of(new HouseholdCommand(rule, Map.copyOf(values)));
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
