package org.zalava.api.extensions.surfaces;

import java.util.List;
import java.util.Objects;

/** Stable descriptor identifying an opt-in declarative surface contributed by a module. */
public record SurfaceDescriptor(
    String surfaceId,
    SurfaceApiVersion apiVersion,
    String title,
    String description,
    SurfaceAccessPolicy accessPolicy,
    List<SurfaceActionDescriptor> actions) {
  private static final String ID_PATTERN = "[a-z0-9][a-z0-9._-]{0,63}";

  public SurfaceDescriptor {
    Objects.requireNonNull(surfaceId, "surfaceId");
    Objects.requireNonNull(apiVersion, "apiVersion");
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(description, "description");
    Objects.requireNonNull(accessPolicy, "accessPolicy");
    if (!surfaceId.matches(ID_PATTERN)) {
      throw new IllegalArgumentException("Invalid surfaceId: " + surfaceId);
    }
    if (title.isBlank()) {
      throw new IllegalArgumentException("Surface title must not be blank");
    }
    if (description.isBlank()) {
      throw new IllegalArgumentException("Surface description must not be blank");
    }
    actions = actions == null ? List.of() : List.copyOf(actions);
  }

  public boolean hasAction(String actionId) {
    if (actionId == null || actionId.isBlank()) {
      return false;
    }
    return actions.stream().anyMatch(action -> action.actionId().equals(actionId));
  }
}
