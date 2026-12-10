package org.zalava.support;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/** Restores {@link DelegatingTestChatModel} to its default deterministic stub after each test. */
public final class ResetTestChatModelExtension implements AfterEachCallback {

  @Override
  public void afterEach(ExtensionContext context) {
    ApplicationContext applicationContext = SpringExtension.getApplicationContext(context);
    applicationContext
        .getBeanProvider(DelegatingTestChatModel.class)
        .ifAvailable(DelegatingTestChatModel::reset);
  }
}
