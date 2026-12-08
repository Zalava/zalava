package org.zalava.api.extensions.surfaces;

import java.util.List;
import java.util.Objects;

/** Declarative section rendered by the host using Zalava's shared surface primitives. */
public record SurfaceSection(
    SurfaceSectionKind kind, String heading, List<SurfaceItem> items, String noticeText) {
  public SurfaceSection {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(heading, "heading");
    if (heading.isBlank()) {
      throw new IllegalArgumentException("Section heading must not be blank");
    }
    items = items == null ? List.of() : List.copyOf(items);
    noticeText = noticeText == null ? "" : noticeText;
  }

  public static SurfaceSection keyValue(String heading, List<SurfaceItem> items) {
    return new SurfaceSection(SurfaceSectionKind.KEY_VALUE, heading, items, "");
  }

  public static SurfaceSection itemList(String heading, List<SurfaceItem> items) {
    return new SurfaceSection(SurfaceSectionKind.ITEM_LIST, heading, items, "");
  }

  public static SurfaceSection notice(String heading, String noticeText) {
    return new SurfaceSection(SurfaceSectionKind.NOTICE, heading, List.of(), noticeText);
  }
}
