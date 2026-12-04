package org.zalava.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.registry.otlp.OtlpMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.zalava.support.ZalavaComponentTest;

@ZalavaComponentTest
class OtlpObservabilityComponentTest {

  @Autowired private ObjectProvider<OtlpMeterRegistry> otlpMeterRegistry;

  @Test
  void otlpMetricsExportIsDisabledByDefault() {
    assertThat(otlpMeterRegistry.getIfAvailable()).isNull();
  }
}
