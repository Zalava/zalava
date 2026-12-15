package org.zalava.assistant.voice.household.application;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.zalava.assistant.voice.household.domain.HouseholdCredential;
import org.zalava.assistant.voice.household.domain.HouseholdScope;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Exact;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Field;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ObjectFields;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Rule;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Text;
import org.zalava.identity.accounts.application.port.out.AccountStore;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;

/**
 * Admins may choose named deployment grants. Neither HTTP caller can supply a tool or its target.
 */
public final class RoomProvisioning {
  private final AccountStore accounts;
  private final Store store;
  private final RuntimeQueries runtime;
  private final Map<String, Command> commands;
  private final SecureRandom random = new SecureRandom();

  public RoomProvisioning(
      AccountStore accounts, Store store, RuntimeQueries runtime, Map<String, Command> commands) {
    this.accounts = accounts;
    this.store = store;
    this.runtime = runtime;
    this.commands = Map.copyOf(commands);
  }

  public interface Store {
    void create(HouseholdScope scope, HouseholdCredential credential);

    boolean replace(long revision, HouseholdScope scope, HouseholdCredential credential);

    List<HouseholdScope> list();
  }

  public enum Kind {
    DEVICE,
    SHARED_LIST_ADD
  }

  public record Command(
      Kind kind,
      String phrase,
      String provider,
      String operation,
      Map<String, String> fixed,
      String itemField) {
    public Command {
      fixed = fixed == null ? Map.of() : Map.copyOf(fixed);
      if (kind == null
          || kind == Kind.DEVICE && (fixed.isEmpty() || itemField != null)
          || kind == Kind.SHARED_LIST_ADD
              && (itemField == null || itemField.isBlank() || fixed.containsKey(itemField)))
        throw new IllegalArgumentException("Invalid room command");
      fields(kind, phrase, provider, operation, fixed, itemField, new UUID(0, 0));
    }

    Rule rule(UUID binding) {
      return fields(kind, phrase, provider, operation, fixed, itemField, binding);
    }

    private static Rule fields(
        Kind kind,
        String phrase,
        String provider,
        String operation,
        Map<String, String> fixed,
        String itemField,
        UUID binding) {
      Map<String, Field> fields = new HashMap<>();
      fixed.forEach((key, value) -> fields.put(key, new Field(true, new Exact(value))));
      if (kind == Kind.SHARED_LIST_ADD) fields.put(itemField, new Field(true, new Text(96)));
      return new Rule(phrase, provider, binding, operation, new ObjectFields(fields));
    }
  }

  public boolean configured(Rule rule) {
    return commands.values().stream()
        .anyMatch(command -> command.rule(rule.generation()).equals(rule));
  }

  public List<Room> rooms(Actor actor) {
    requireAdmin(actor, "inspect", 0);
    return store.list().stream()
        .map(
            scope ->
                new Room(
                    scope.roomId(),
                    scope.revision(),
                    scope.status(),
                    scope.rules().stream()
                        .flatMap(
                            rule ->
                                commands.entrySet().stream()
                                    .filter(
                                        entry ->
                                            entry.getValue().rule(rule.generation()).equals(rule))
                                    .map(Map.Entry::getKey))
                        .sorted()
                        .toList()))
        .toList();
  }

  public List<Option> options(Actor actor) {
    requireAdmin(actor, "inspect", 0);
    return commands.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(
            entry ->
                new Option(
                    entry.getKey(),
                    entry.getValue().phrase(),
                    entry.getValue().provider(),
                    entry.getValue().operation(),
                    entry.getValue().fixed(),
                    entry.getValue().kind(),
                    entry.getValue().itemField()))
        .toList();
  }

  public record Option(
      String name,
      String phrase,
      String provider,
      String operation,
      Map<String, String> fixed,
      Kind kind,
      String itemField) {}

  public record Room(
      String room, long revision, HouseholdScope.Status status, List<String> commands) {}

  public HouseholdCredential.Issued issue(
      Actor actor, String room, long revision, List<String> selections) {
    requireAdmin(actor, room, revision);
    if (selections == null
        || selections.size() > 128
        || selections.stream().anyMatch(name -> name == null || !commands.containsKey(name)))
      throw new IllegalArgumentException("Unknown command");
    var rules = selections.stream().map(commands::get).map(this::bind).toList();
    if (rules.stream().map(Rule::phrase).distinct().count() != rules.size())
      throw new IllegalArgumentException("Duplicate command");
    var scope = new HouseholdScope(room, revision + 1, HouseholdScope.Status.ACTIVE, rules);
    var issued = HouseholdCredential.issue(random);
    if (revision == 0) store.create(scope, issued.verifier());
    else if (!store.replace(revision, scope, issued.verifier())) throw new Conflict();
    return issued;
  }

  public void revoke(Actor actor, String room, long revision) {
    requireAdmin(actor, room, revision);
    if (revision < 1) throw new IllegalArgumentException("Missing revision");
    var scope = new HouseholdScope(room, revision + 1, HouseholdScope.Status.REVOKED, List.of());
    if (!store.replace(revision, scope, HouseholdCredential.issue(random).verifier()))
      throw new Conflict();
  }

  private Rule bind(Command command) {
    return runtime
        .withBoundProvider(
            command.provider(),
            (binding, provider) -> {
              var tools =
                  provider.listTools().stream()
                      .filter(tool -> command.operation().equals(tool.name()))
                      .toList();
              if (tools.size() != 1 || !tools.getFirst().sideEffecting()) throw new Conflict();
              return command.rule(binding);
            })
        .orElseThrow(Conflict::new);
  }

  private void requireAdmin(Actor actor, String room, long revision) {
    if (actor == null
        || accounts
            .findById(actor.accountId())
            .filter(
                account ->
                    account.enabled()
                        && !account.passwordChangeRequired()
                        && account.role() == AccountRole.ADMIN)
            .isEmpty()) throw new Forbidden();
    if (room == null
        || !room.matches("[a-z0-9][a-z0-9_-]{0,62}")
        || revision < 0
        || revision == Long.MAX_VALUE)
      throw new IllegalArgumentException("Invalid room or revision");
  }

  public static final class Conflict extends RuntimeException {}

  public static final class Forbidden extends RuntimeException {}
}
