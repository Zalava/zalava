package org.zalava.assistant.voice.household.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** An explicit room authority. It is not a user account or an approval decision. */
public record HouseholdScope(
    String roomId,
    long revision,
    Status status,
    List<Rule> rules,
    boolean conversational,
    List<ToolGrant> toolGrants) {
  public HouseholdScope {
    roomId = identifier(roomId, "roomId");
    if (revision < 1) throw new IllegalArgumentException("revision must be positive");
    Objects.requireNonNull(status, "status");
    rules = List.copyOf(rules);
    toolGrants = List.copyOf(Objects.requireNonNull(toolGrants, "toolGrants"));
  }

  public HouseholdScope(String roomId, long revision, Status status, List<Rule> rules) {
    this(roomId, revision, status, rules, false, List.of());
  }

  public enum Status {
    ACTIVE,
    REVOKED
  }

  /**
   * Checks a currently resolved scope against the actual provider generation and full arguments. A
   * caller must reload the scope and provider generation immediately before dispatch.
   */
  public boolean allows(String providerId, UUID generation, String operation, Map<String, ?> args) {
    return status == Status.ACTIVE
        && generation != null
        && args != null
        && rules.stream().anyMatch(rule -> rule.matches(providerId, generation, operation, args));
  }

  /** Checks whether this room explicitly holds a provenance-bound conversational tool grant. */
  public boolean allowsTool(
      String providerId, UUID generation, String operation, boolean sideEffecting) {
    return status == Status.ACTIVE
        && generation != null
        && toolGrants.stream()
            .anyMatch(grant -> grant.matches(providerId, generation, operation, sideEffecting));
  }

  public boolean supportsConversation() {
    return status == Status.ACTIVE && (conversational || !toolGrants.isEmpty());
  }

  public record ToolGrant(
      String providerId, UUID generation, String operation, boolean sideEffecting) {
    public ToolGrant {
      providerId = identifier(providerId, "providerId");
      Objects.requireNonNull(generation, "generation");
      operation = identifier(operation, "operation");
    }

    public boolean matches(
        String provider, UUID currentGeneration, String tool, boolean currentSideEffecting) {
      return providerId.equals(provider)
          && generation.equals(currentGeneration)
          && operation.equals(tool)
          && sideEffecting == currentSideEffecting;
    }
  }

  public record Rule(
      String phrase, String providerId, UUID generation, String operation, ObjectFields arguments) {
    public Rule {
      phrase = identifier(phrase, "phrase");
      if (!phrase.contains(" ")) throw new IllegalArgumentException("use a complete command");
      providerId = identifier(providerId, "providerId");
      operation = identifier(operation, "operation");
      Objects.requireNonNull(generation, "generation");
      Objects.requireNonNull(arguments, "arguments");
    }

    private boolean matches(
        String provider, UUID currentGeneration, String tool, Map<String, ?> args) {
      return providerId.equals(provider)
          && generation.equals(currentGeneration)
          && operation.equals(tool)
          && arguments.matches(args);
    }
  }

  /** A closed schema: unexpected fields, null values and missing required fields fail closed. */
  public record ObjectFields(Map<String, Field> fields) implements ValueRule {
    public ObjectFields {
      Objects.requireNonNull(fields, "fields");
      fields.forEach(
          (name, field) -> {
            identifier(name, "field name");
            Objects.requireNonNull(field, "field");
          });
      fields = Map.copyOf(fields);
    }

    @Override
    public boolean matches(Object value) {
      if (!(value instanceof Map<?, ?> values)) return false;
      if (!fields.keySet().containsAll(values.keySet())) return false;
      for (var entry : fields.entrySet()) {
        if (!values.containsKey(entry.getKey())) {
          if (entry.getValue().required()) return false;
          continue;
        }
        if (!entry.getValue().rule().matches(values.get(entry.getKey()))) return false;
      }
      return true;
    }
  }

  public record Field(boolean required, ValueRule rule) {
    public Field {
      Objects.requireNonNull(rule, "rule");
    }
  }

  public sealed interface ValueRule permits ObjectFields, Exact, Text {
    boolean matches(Object value);
  }

  /** A literal value; strings are never treated as patterns or wildcards. */
  public record Exact(Object value) implements ValueRule {
    public Exact {
      if (!(value instanceof String || value instanceof Boolean || value instanceof Number))
        throw new IllegalArgumentException("exact value must be a scalar");
      if (value instanceof Number number) value = numeric(number);
    }

    @Override
    public boolean matches(Object actual) {
      if (value instanceof Number expected && actual instanceof Number number) {
        try {
          return numeric(expected).compareTo(numeric(number)) == 0;
        } catch (NumberFormatException invalid) {
          return false;
        }
      }
      return value.equals(actual);
    }
  }

  /** Bounded user-supplied content, intended for explicitly configured shared-list text. */
  public record Text(int maxCodePoints) implements ValueRule {
    public Text {
      if (maxCodePoints < 1 || maxCodePoints > 2048)
        throw new IllegalArgumentException("text limit must be between 1 and 2048");
    }

    @Override
    public boolean matches(Object value) {
      if (!(value instanceof String text) || text.isBlank()) return false;
      return text.codePointCount(0, text.length()) <= maxCodePoints
          && text.codePoints().noneMatch(Character::isISOControl);
    }
  }

  private static String identifier(String value, String name) {
    if (value == null
        || value.isBlank()
        || value.length() > 200
        || !value.equals(value.trim())
        || value.indexOf('*') >= 0
        || value.codePoints().anyMatch(Character::isISOControl))
      throw new IllegalArgumentException(name + " must be a concrete identifier");
    return value;
  }

  private static BigDecimal numeric(Number value) {
    return new BigDecimal(value.toString());
  }
}
