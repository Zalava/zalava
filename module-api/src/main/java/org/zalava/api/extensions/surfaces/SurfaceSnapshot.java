package org.zalava.api.extensions.surfaces;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Deterministic, host-validated snapshot produced by a {@link ZalavaSurfaceExtension}. Contains
 * structured data only—never arbitrary HTML, CSS, JavaScript, or third-party component names.
 */
public record SurfaceSnapshot(
    SurfaceDescriptor descriptor,
    String summary,
    String statusMessage,
    List<SurfaceSection> sections) {
  public SurfaceSnapshot {
    Objects.requireNonNull(descriptor, "descriptor");
    summary = summary == null ? "" : summary;
    statusMessage = statusMessage == null ? "" : statusMessage;
    sections = sections == null ? List.of() : List.copyOf(sections);
    for (SurfaceSection section : sections) {
      for (SurfaceItem item : section.items()) {
        if (!item.actionId().isBlank() && !descriptor.hasAction(item.actionId())) {
          throw new IllegalArgumentException(
              "Item " + item.id() + " references undeclared actionId: " + item.actionId());
        }
      }
    }
  }

  public static Builder builder(SurfaceDescriptor descriptor) {
    return new Builder(descriptor);
  }

  public static final class Builder {
    private final SurfaceDescriptor descriptor;
    private String summary = "";
    private String statusMessage = "";
    private final List<SurfaceSection> sections = new ArrayList<>();

    private Builder(SurfaceDescriptor descriptor) {
      this.descriptor = Objects.requireNonNull(descriptor, "descriptor");
    }

    public Builder summary(String summary) {
      this.summary = summary == null ? "" : summary;
      return this;
    }

    public Builder statusMessage(String statusMessage) {
      this.statusMessage = statusMessage == null ? "" : statusMessage;
      return this;
    }

    public Builder addSection(SurfaceSection section) {
      this.sections.add(Objects.requireNonNull(section, "section"));
      return this;
    }

    public SurfaceSnapshot build() {
      return new SurfaceSnapshot(descriptor, summary, statusMessage, sections);
    }
  }
}
