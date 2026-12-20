package org.zalava.assistant.voice.household.adapter.out.runtime;

import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import org.zalava.api.InvocationContext;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor.Operations;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor.Outcome;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor.ToolExecution;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator.RoomPrincipal;
import org.zalava.assistant.voice.household.domain.HouseholdRoomToolPolicy;
import org.zalava.capabilities.operation.application.DefaultProviderToolOperations;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperationException;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;

/** Room grants never resolve personal tools, read provider data or consume chat approvals. */
public final class RuntimeHouseholdOperations implements Operations {
  private static final System.Logger AUDIT =
      System.getLogger(RuntimeHouseholdOperations.class.getName());
  private static final String ROOM_REVISION = "roomRevision";
  private final RuntimeQueries runtime;

  public RuntimeHouseholdOperations(RuntimeQueries runtime) {
    this.runtime = runtime;
  }

  @Override
  public Outcome invoke(
      RoomPrincipal principal,
      String providerId,
      String operation,
      Map<String, Object> arguments,
      Predicate<UUID> authorized) {
    Outcome outcome = Outcome.UNKNOWN;
    try {
      outcome =
          runtime
              .withBoundProvider(
                  providerId,
                  (binding, provider) -> {
                    if (!authorized.test(binding)) return Outcome.DENIED;
                    var matches =
                        provider.listTools().stream()
                            .filter(tool -> operation.equals(tool.name()))
                            .toList();
                    if (matches.size() != 1 || !matches.getFirst().sideEffecting())
                      return Outcome.DENIED;
                    try {
                      DefaultProviderToolOperations.validateActionArguments(
                          provider, matches.getFirst(), arguments);
                    } catch (ProviderToolOperationException denied) {
                      return Outcome.DENIED;
                    }
                    var context =
                        new InvocationContext(
                            "room:" + principal.roomId(),
                            false,
                            Map.of(ROOM_REVISION, Long.toString(principal.revision())));
                    var result = provider.callTool(operation, arguments, context);
                    return result.success() ? Outcome.EXECUTED : Outcome.UNKNOWN;
                  })
              .orElse(Outcome.DENIED);
      return outcome;
    } finally {
      AUDIT.log(
          System.Logger.Level.INFO,
          "Room action actor={0} revision={1} provider={2} operation={3} outcome={4}",
          "room:" + principal.roomId(),
          principal.revision(),
          providerId,
          operation,
          outcome);
    }
  }

  @Override
  public ToolExecution invokeTool(
      RoomPrincipal principal,
      String providerId,
      String operation,
      Map<String, Object> arguments,
      BiPredicate<UUID, Boolean> authorized) {
    Outcome outcome = Outcome.UNKNOWN;
    try {
      ToolExecution result =
          runtime
              .withBoundProvider(
                  providerId,
                  (binding, provider) -> {
                    var matches =
                        provider.listTools().stream()
                            .filter(tool -> operation.equals(tool.name()))
                            .toList();
                    if (matches.size() != 1) return ToolExecution.denied();
                    var tool = matches.getFirst();
                    if (!HouseholdRoomToolPolicy.eligible(provider, tool)
                        || !authorized.test(binding, tool.sideEffecting()))
                      return ToolExecution.denied();
                    try {
                      DefaultProviderToolOperations.validateActionArguments(
                          provider, tool, arguments);
                    } catch (ProviderToolOperationException denied) {
                      return ToolExecution.denied();
                    }
                    var context =
                        new InvocationContext(
                            "room:" + principal.roomId(),
                            false,
                            Map.of(ROOM_REVISION, Long.toString(principal.revision())));
                    var callResult = provider.callTool(operation, arguments, context);
                    return new ToolExecution(
                        callResult.success() ? Outcome.EXECUTED : Outcome.FAILED,
                        callResult.content());
                  })
              .orElseGet(ToolExecution::denied);
      outcome = result.outcome();
      return result;
    } finally {
      AUDIT.log(
          System.Logger.Level.INFO,
          "Room action actor={0} revision={1} provider={2} operation={3} outcome={4}",
          "room:" + principal.roomId(),
          principal.revision(),
          providerId,
          operation,
          outcome);
    }
  }
}
