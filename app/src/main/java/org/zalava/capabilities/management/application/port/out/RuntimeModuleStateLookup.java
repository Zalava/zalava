package org.zalava.capabilities.management.application.port.out;

/** Reads the current runtime lifecycle state of a loaded module. */
@FunctionalInterface
public interface RuntimeModuleStateLookup {
  String state(String moduleId);
}
