package org.zalava.api.extensions.surfaces;

import java.util.Map;
import java.util.Objects;

/** Single declarative row inside a key-value or item-list surface section. */
public record SurfaceItem(
    String id,
    String title,
    String subtitle,
    String badge,
    String actionId,
    String actionLabel,
    Map<String, String> actionValues) {
  public SurfaceItem {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(title, "title");
    if (id.isBlank()) {
      throw new IllegalArgumentException("Item id must not be blank");
    }
    if (title.isBlank()) {
      throw new IllegalArgumentException("Item title must not be blank");
    }
    subtitle = subtitle == null ? "" : subtitle;
    badge = badge == null ? "" : badge;
    actionId = actionId == null ? "" : actionId;
    actionLabel = actionLabel == null ? "" : actionLabel;
    actionValues = actionValues == null ? Map.of() : Map.copyOf(actionValues);
  }

  public static SurfaceItem keyValue(String id, String label, String value) {
    return new SurfaceItem(id, label, value, "", "", "", Map.of());
  }

  public static SurfaceItem actionable(
      String id,
      String title,
      String subtitle,
      String badge,
      String actionId,
      String actionLabel,
      Map<String, String> actionValues) {
    return new SurfaceItem(id, title, subtitle, badge, actionId, actionLabel, actionValues);
  }
}
