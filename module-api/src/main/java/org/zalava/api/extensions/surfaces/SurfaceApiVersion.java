package org.zalava.api.extensions.surfaces;

/** Version identifier for Zalava's opt-in declarative module surface contract. */
public enum SurfaceApiVersion {
  V1("1.0");

  private final String wireValue;

  SurfaceApiVersion(String wireValue) {
    this.wireValue = wireValue;
  }

  public String wireValue() {
    return wireValue;
  }
}
