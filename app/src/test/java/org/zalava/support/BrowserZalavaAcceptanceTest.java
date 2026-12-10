package org.zalava.support;

import com.microsoft.playwright.junit.UsePlaywright;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@UsePlaywright
@ExtendWith(ResetTestChatModelExtension.class)
@ContextConfiguration(initializers = SecureZalavaComponentTestInitializer.class)
@Import(ZalavaComponentTestConfiguration.class)
public @interface BrowserZalavaAcceptanceTest {}
