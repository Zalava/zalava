package org.zalava.api.extensions.surfaces;

import java.util.Objects;

/** Declarative input field metadata for a module surface action. */
public record SurfaceActionField(String name, String label, String type, boolean required) {
  public SurfaceActionField {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(label, "label");
    Objects.requireNonNull(type, "type");
    if (name.isBlank()) {
      throw new IllegalArgumentException("Field name must not be blank");
    }
    if (label.isBlank()) {
      throw new IllegalArgumentException("Field label must not be blank");
    }
    if (type.isBlank()) {
      throw new IllegalArgumentException("Field type must not be blank");
    }
  }
}
