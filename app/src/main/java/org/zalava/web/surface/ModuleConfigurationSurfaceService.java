package org.zalava.web.surface;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.zalava.api.ZalavaModule;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.modules.catalog.FileSystemModuleConfigurationStore;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.catalog.ModuleConfigurationValidator;
import org.zalava.modules.runtime.ManagedZalavaRuntime;
import org.zalava.modules.runtime.ZalavaRuntime;
import org.zalava.web.ui.ModuleConfigurationForm;

/**
 * Produces deterministic A2UI Protocol 1.0 module configuration surfaces and processes
 * authenticated, server-bound, secret-safe submissions through Zalava's existing module
 * configuration validation and persistence services.
 */
@Service
public final class ModuleConfigurationSurfaceService {

  private static final int MAX_VALUE_LENGTH = 2 * 1024 * 1024;
  private static final ModuleConfigurationValidator CONFIGURATION_VALIDATOR =
      new ModuleConfigurationValidator();

  private final ZalavaRuntime runtime;
  private final FileSystemModuleConfigurationStore configurationStore;
  private final TrustedSurfaceRegistry registry;

  public ModuleConfigurationSurfaceService(
      ZalavaRuntime runtime,
      FileSystemModuleConfigurationStore configurationStore,
      TrustedSurfaceRegistry registry) {
    this.runtime = runtime;
    this.configurationStore = configurationStore;
    this.registry = registry;
  }

  public A2uiProtocol.SurfaceEnvelope load(Actor actor, AccountRole role, String moduleId) {
    requireAdministrator(role);
    ZalavaModule module = requireModule(moduleId);
    String surfaceId =
        "module-config-" + moduleId + "-" + UUID.randomUUID().toString().substring(0, 8);
    return buildEnvelope(actor, module, surfaceId, "", Map.of(), Map.of());
  }

  public ActionOutcome submit(Actor actor, AccountRole role, ActionSubmission submission) {
    requireAdministrator(role);
    if (submission == null) {
      throw new InvalidSubmissionException("Action submission is required.", Map.of());
    }
    A2uiProtocol.ActionType actionType =
        A2uiProtocol.ActionType.fromWireValue(submission.actionId());
    if (actionType != A2uiProtocol.ActionType.SAVE_MODULE_CONFIGURATION) {
      throw new RejectedTokenException(TrustedSurfaceRegistry.RejectionReason.ACTION_MISMATCH);
    }
    TrustedSurfaceRegistry.ValidationOutcome tokenOutcome =
        registry.consume(
            actor,
            submission.actionToken(),
            submission.surfaceId(),
            submission.moduleId(),
            actionType);
    if (!tokenOutcome.accepted()) {
      throw new RejectedTokenException(tokenOutcome.reason());
    }
    ZalavaModule module = requireModule(submission.moduleId());
    Map<String, String> values = sanitizeSubmittedMap(submission.values());
    Map<String, String> replacementSecrets = sanitizeSubmittedMap(submission.replacementSecrets());

    ModuleConfigurationSnapshot previous = latestSnapshot(module);
    List<ModuleConfigurationForm.Field> formFields =
        ModuleConfigurationForm.fields(module.configuration(), previous.factories());

    Map<String, String> combined = new LinkedHashMap<>();
    for (ModuleConfigurationForm.Field field : formFields) {
      if (values.containsKey(field.path())) {
        combined.put(field.name(), values.get(field.path()));
      }
      if (field.secretReference() && replacementSecrets.containsKey(field.path())) {
        combined.put(field.replacementSecretName(), replacementSecrets.get(field.path()));
      }
    }

    try {
      Map<String, Object> factories = ModuleConfigurationForm.document(formFields, combined);
      CONFIGURATION_VALIDATOR.validateDocument(module.configuration(), factories);
      Map<String, String> references = secretReferences(formFields, factories);
      Map<String, String> secrets = existingSecrets(module.descriptor().moduleId(), references);
      replaceSecrets(formFields, factories, combined, secrets);
      configurationStore.saveCandidate(
          new ModuleConfigurationSnapshot(
              module.descriptor().moduleId(),
              module.descriptor().version(),
              Integer.toHexString(module.configuration().jsonSchema().hashCode()),
              factories,
              references),
          secrets);
      String statusMessage;
      if (runtime instanceof ManagedZalavaRuntime managedRuntime) {
        try {
          managedRuntime.applyCandidate(module.descriptor().moduleId());
        } catch (RuntimeException activationFailure) {
          A2uiProtocol.SurfaceEnvelope refreshed =
              buildEnvelope(actor, module, submission.surfaceId(), "", Map.of(), values);
          return new ActionOutcome(
              SubmissionStatus.VALIDATION_FAILED,
              "Module configuration could not be activated. Previous settings remain active.",
              Map.of(),
              refreshed);
        }
        statusMessage = "Configuration saved and applied. Start the module when ready.";
      } else {
        statusMessage = "Configuration saved.";
      }
      A2uiProtocol.SurfaceEnvelope refreshed =
          buildEnvelope(actor, module, submission.surfaceId(), statusMessage, Map.of(), Map.of());
      return new ActionOutcome(SubmissionStatus.SAVED, statusMessage, Map.of(), refreshed);
    } catch (ModuleConfigurationForm.FieldInputException invalidField) {
      String fieldPath = stripPrefix(invalidField.field());
      Map<String, String> fieldErrors = Map.of(fieldPath, invalidField.getMessage());
      A2uiProtocol.SurfaceEnvelope refreshed =
          buildEnvelope(actor, module, submission.surfaceId(), "", fieldErrors, values);
      return new ActionOutcome(
          SubmissionStatus.VALIDATION_FAILED, invalidField.getMessage(), fieldErrors, refreshed);
    } catch (IllegalArgumentException invalid) {
      Map<String, String> fieldErrors = inferFieldErrors(formFields, invalid.getMessage());
      A2uiProtocol.SurfaceEnvelope refreshed =
          buildEnvelope(actor, module, submission.surfaceId(), "", fieldErrors, values);
      return new ActionOutcome(
          SubmissionStatus.VALIDATION_FAILED, invalid.getMessage(), fieldErrors, refreshed);
    }
  }

  public ActionOutcome discardCandidate(
      Actor actor, AccountRole role, ActionSubmission submission) {
    requireAdministrator(role);
    if (submission == null) {
      throw new InvalidSubmissionException("Action submission is required.", Map.of());
    }
    A2uiProtocol.ActionType actionType =
        A2uiProtocol.ActionType.fromWireValue(submission.actionId());
    if (actionType != A2uiProtocol.ActionType.DISCARD_MODULE_CONFIGURATION) {
      throw new RejectedTokenException(TrustedSurfaceRegistry.RejectionReason.ACTION_MISMATCH);
    }
    TrustedSurfaceRegistry.ValidationOutcome tokenOutcome =
        registry.consume(
            actor,
            submission.actionToken(),
            submission.surfaceId(),
            submission.moduleId(),
            actionType);
    if (!tokenOutcome.accepted()) {
      throw new RejectedTokenException(tokenOutcome.reason());
    }
    ZalavaModule module = requireModule(submission.moduleId());
    configurationStore.cancelCandidate(module.descriptor().moduleId());
    String statusMessage = "Pending configuration changes discarded.";
    A2uiProtocol.SurfaceEnvelope refreshed =
        buildEnvelope(actor, module, submission.surfaceId(), statusMessage, Map.of(), Map.of());
    return new ActionOutcome(SubmissionStatus.SAVED, statusMessage, Map.of(), refreshed);
  }

  private A2uiProtocol.SurfaceEnvelope buildEnvelope(
      Actor actor,
      ZalavaModule module,
      String surfaceId,
      String statusMessage,
      Map<String, String> fieldErrors,
      Map<String, String> submittedOverrides) {
    String moduleId = module.descriptor().moduleId();
    ModuleConfigurationSnapshot snapshot = latestSnapshot(module);
    List<ModuleConfigurationForm.Field> fields =
        ModuleConfigurationForm.fieldsForDisplay(module.configuration(), snapshot.factories());
    TrustedSurfaceRegistry.IssuedBinding issued =
        registry.issue(
            actor, surfaceId, moduleId, A2uiProtocol.ActionType.SAVE_MODULE_CONFIGURATION);
    boolean candidatePresent = configurationStore.candidate(moduleId).isPresent();
    TrustedSurfaceRegistry.IssuedBinding discardBinding =
        candidatePresent
            ? registry.issue(
                actor, surfaceId, moduleId, A2uiProtocol.ActionType.DISCARD_MODULE_CONFIGURATION)
            : null;

    List<Map<String, Object>> serializedFields = new ArrayList<>();
    for (ModuleConfigurationForm.Field field : fields) {
      boolean hasStoredSecret =
          field.secretReference()
              && field.value() != null
              && !field.value().isBlank()
              && (configurationStore.candidateSecrets(moduleId).resolve(field.value()).isPresent()
                  || configurationStore.secrets(moduleId).resolve(field.value()).isPresent());
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("path", field.path());
      item.put("name", field.name());
      item.put("replacementSecretName", field.replacementSecretName());
      item.put("label", field.label());
      item.put("type", field.type());
      item.put("required", field.required());
      item.put("secretReference", field.secretReference());
      item.put("secretConfigured", hasStoredSecret);
      item.put(
          "value",
          submittedOverrides.containsKey(field.path())
              ? submittedOverrides.get(field.path())
              : (field.value() == null ? "" : field.value()));
      item.put("description", field.description() == null ? "" : field.description());
      item.put("sectionPath", field.sectionPath() == null ? "" : field.sectionPath());
      item.put("sectionTitle", field.sectionTitle() == null ? "" : field.sectionTitle());
      item.put(
          "sectionDescription",
          field.sectionDescription() == null ? "" : field.sectionDescription());
      item.put("examples", field.examples() == null ? List.of() : field.examples());
      item.put(
          "exampleObservations",
          field.exampleObservations() == null ? Map.of() : field.exampleObservations());
      if (fieldErrors.containsKey(field.path())) {
        item.put("error", fieldErrors.get(field.path()));
      }
      serializedFields.add(Map.copyOf(item));
    }

    Map<String, Object> rootComponent = new LinkedHashMap<>();
    rootComponent.put("id", A2uiProtocol.ROOT_COMPONENT_ID);
    rootComponent.put("component", A2uiProtocol.COMPONENT_MODULE_CONFIG_FORM);
    rootComponent.put("moduleId", moduleId);
    rootComponent.put("displayName", module.descriptor().displayName());
    rootComponent.put("version", module.descriptor().version());
    rootComponent.put("configurationStatus", configurationStore.status(moduleId).name());
    rootComponent.put("surfaceId", surfaceId);
    rootComponent.put("actionId", A2uiProtocol.ActionType.SAVE_MODULE_CONFIGURATION.wireValue());
    rootComponent.put("actionToken", issued.actionToken());
    rootComponent.put("candidatePresent", candidatePresent);
    rootComponent.put(
        "discardActionId",
        discardBinding == null
            ? ""
            : A2uiProtocol.ActionType.DISCARD_MODULE_CONFIGURATION.wireValue());
    rootComponent.put(
        "discardActionToken", discardBinding == null ? "" : discardBinding.actionToken());
    rootComponent.put("expiresAt", issued.expiresAt().toString());
    rootComponent.put("statusMessage", statusMessage == null ? "" : statusMessage);
    rootComponent.put("fallbackUrl", "/modules/" + moduleId);
    rootComponent.put("fields", List.copyOf(serializedFields));

    List<Map<String, Object>> messages =
        List.of(
            A2uiProtocol.createSurfaceMessage(surfaceId),
            A2uiProtocol.updateComponentsMessage(surfaceId, List.of(Map.copyOf(rootComponent))));
    return new A2uiProtocol.SurfaceEnvelope(
        surfaceId,
        A2uiProtocol.CATALOG_ID,
        A2uiProtocol.PROTOCOL_VERSION,
        moduleId,
        issued.expiresAt().toString(),
        messages);
  }

  private void requireAdministrator(AccountRole role) {
    if (role != AccountRole.ADMIN) {
      throw new ForbiddenSurfaceAccessException("Administrator role is required.");
    }
  }

  private ZalavaModule requireModule(String moduleId) {
    if (moduleId == null || moduleId.isBlank()) {
      throw new ModuleNotFoundException("Module identifier is required.");
    }
    return runtime.modules().stream()
        .filter(candidate -> candidate.descriptor().moduleId().equals(moduleId))
        .findFirst()
        .orElseThrow(() -> new ModuleNotFoundException("Unknown module: " + moduleId));
  }

  private ModuleConfigurationSnapshot latestSnapshot(ZalavaModule module) {
    String moduleId = module.descriptor().moduleId();
    return configurationStore
        .candidate(moduleId)
        .or(() -> configurationStore.active(moduleId))
        .orElseGet(
            () ->
                new ModuleConfigurationSnapshot(
                    moduleId,
                    module.descriptor().version(),
                    Integer.toHexString(module.configuration().jsonSchema().hashCode()),
                    Map.of(),
                    Map.of()));
  }

  private Map<String, String> secretReferences(
      List<ModuleConfigurationForm.Field> fields, Map<String, Object> factories) {
    Map<String, String> references = new HashMap<>();
    for (ModuleConfigurationForm.Field field : fields) {
      if (field.secretReference()) {
        Object value = valueAt(factories, field.path());
        if (value instanceof String reference && !reference.isBlank()) {
          references.put(field.path(), reference);
        }
      }
    }
    return Map.copyOf(references);
  }

  private Map<String, String> existingSecrets(String moduleId, Map<String, String> references) {
    Map<String, String> values = new HashMap<>();
    for (String reference : references.values()) {
      configurationStore
          .candidateSecrets(moduleId)
          .resolve(reference)
          .or(() -> configurationStore.secrets(moduleId).resolve(reference))
          .ifPresent(value -> values.put(reference, new String(value)));
    }
    return values;
  }

  private static void replaceSecrets(
      List<ModuleConfigurationForm.Field> fields,
      Map<String, Object> factories,
      Map<String, String> submitted,
      Map<String, String> secrets) {
    for (ModuleConfigurationForm.Field field : fields) {
      String replacement = submitted.get(field.replacementSecretName());
      Object reference = valueAt(factories, field.path());
      if (field.secretReference()
          && replacement != null
          && !replacement.isBlank()
          && reference instanceof String key) {
        secrets.put(key, replacement);
      }
    }
  }

  @SuppressWarnings("unchecked")
  private static Object valueAt(Map<String, Object> values, String path) {
    Object current = values;
    for (String segment : path.split("\\.")) {
      if (!(current instanceof Map<?, ?> map)) {
        return null;
      }
      current = ((Map<String, Object>) map).get(segment);
    }
    return current;
  }

  private static Map<String, String> sanitizeSubmittedMap(Map<String, String> raw) {
    if (raw == null || raw.isEmpty()) return Map.of();
    Map<String, String> cleaned = new LinkedHashMap<>();
    for (Map.Entry<String, String> entry : raw.entrySet()) {
      String key = entry.getKey();
      String value = entry.getValue();
      if (key == null || key.isBlank()) continue;
      if (value != null && value.length() > MAX_VALUE_LENGTH) {
        throw new InvalidSubmissionException(
            "Field value exceeds maximum length.", Map.of(key, "Value is too long."));
      }
      cleaned.put(key, value == null ? "" : value);
    }
    return Map.copyOf(cleaned);
  }

  private static String stripPrefix(String name) {
    if (name == null) return "";
    return name.startsWith("configuration.") ? name.substring("configuration.".length()) : name;
  }

  private static Map<String, String> inferFieldErrors(
      List<ModuleConfigurationForm.Field> fields, String message) {
    if (message == null || message.isBlank()) return Map.of();
    Map<String, String> matched = new LinkedHashMap<>();
    for (ModuleConfigurationForm.Field field : fields) {
      if (message.contains(field.path())) {
        matched.put(field.path(), message);
      }
    }
    return Map.copyOf(matched);
  }

  public enum SubmissionStatus {
    SAVED,
    VALIDATION_FAILED
  }

  public record ActionSubmission(
      String surfaceId,
      String moduleId,
      String actionId,
      String actionToken,
      Map<String, String> values,
      Map<String, String> replacementSecrets,
      List<PermissionEdit> permissionEdits) {}

  public record PermissionEdit(
      String actionId,
      String moduleId,
      String providerId,
      String target,
      String before,
      String after) {}

  public record ActionOutcome(
      SubmissionStatus status,
      String message,
      Map<String, String> fieldErrors,
      A2uiProtocol.SurfaceEnvelope surface) {
    public ActionOutcome {
      fieldErrors = Map.copyOf(fieldErrors);
    }
  }

  public static final class ForbiddenSurfaceAccessException extends RuntimeException {
    public ForbiddenSurfaceAccessException(String message) {
      super(message);
    }
  }

  public static final class ModuleNotFoundException extends RuntimeException {
    public ModuleNotFoundException(String message) {
      super(message);
    }
  }

  public static final class InvalidSubmissionException extends RuntimeException {
    private final Map<String, String> fieldErrors;

    public InvalidSubmissionException(String message, Map<String, String> fieldErrors) {
      super(message);
      this.fieldErrors = Map.copyOf(fieldErrors);
    }

    public Map<String, String> fieldErrors() {
      return fieldErrors;
    }
  }

  public static final class RejectedTokenException extends RuntimeException {
    private final TrustedSurfaceRegistry.RejectionReason reason;

    public RejectedTokenException(TrustedSurfaceRegistry.RejectionReason reason) {
      super("Surface action token rejected: " + reason);
      this.reason = reason;
    }

    public TrustedSurfaceRegistry.RejectionReason reason() {
      return reason;
    }
  }
}
