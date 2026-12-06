package org.zalava.capabilities.management.application.port.out;

import java.util.Map;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;

/** Outbound port for persisting module configuration candidates and driving module lifecycle. */
public interface ModuleConfigurationWriter {

  void saveCandidatePreservingSecrets(
      ModuleConfigurationSnapshot snapshot, Map<String, String> preservedSecretReferences);

  /** Applies the saved candidate live when supported; returns true if applied without restart. */
  boolean applyCandidateIfSupported(String moduleId);

  void startModule(String moduleId);

  void stopModule(String moduleId);
}
