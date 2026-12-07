package org.zalava.api.extensions.surfaces;

/** Closed set of host-owned declarative section primitives available to module surfaces. */
public enum SurfaceSectionKind {
  KEY_VALUE("key-value"),
  ITEM_LIST("item-list"),
  NOTICE("notice");

  private final String wireValue;

  SurfaceSectionKind(String wireValue) {
    this.wireValue = wireValue;
  }

  public String wireValue() {
    return wireValue;
  }
}
