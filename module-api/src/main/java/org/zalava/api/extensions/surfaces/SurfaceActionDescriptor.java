package org.zalava.api.extensions.surfaces;

import java.util.List;
import java.util.Objects;

/** Declarative metadata for an action that a module surface accepts through host policy. */
public record SurfaceActionDescriptor(
    String actionId,
    String label,
    boolean destructive,
    boolean confirmationRequired,
    List<SurfaceActionField> fields) {
  private static final String ID_PATTERN = "[a-z0-9][a-z0-9._-]{0,63}";

  public SurfaceActionDescriptor {
    Objects.requireNonNull(actionId, "actionId");
    Objects.requireNonNull(label, "label");
    if (!actionId.matches(ID_PATTERN)) {
      throw new IllegalArgumentException("Invalid surface actionId: " + actionId);
    }
    if (label.isBlank()) {
      throw new IllegalArgumentException("Action label must not be blank");
    }
    fields = fields == null ? List.of() : List.copyOf(fields);
  }

  public SurfaceActionDescriptor(
      String actionId, String label, boolean destructive, boolean confirmationRequired) {
    this(actionId, label, destructive, confirmationRequired, List.of());
  }
}
