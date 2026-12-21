package org.eclipse.slm.common.startup.test;

import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.annotation.AliasFor;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a start-up test: the real application of a service (given with {@link #classes()}) is started in a Spring
 * context with the configuration of the service itself. The test class has to call
 * {@link StartupTestSupport#start} in a static initializer and register the result with a
 * {@code @DynamicPropertySource}. Tagged {@value StartupTestSupport#TAG} so that the build can run them in a job of
 * their own ({@code -Dgroups=startup}) or leave them out ({@code -DexcludedGroups=startup}).
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Tag(StartupTestSupport.TAG)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        StartupTestSupport.CONFIG_LOCATION,
        "spring.cloud.consul.enabled=false", "spring.cloud.consul.config.enabled=false",
        "spring.cloud.consul.discovery.enabled=false", "spring.cloud.discovery.enabled=false"})
public @interface StartupTest {

    /** The {@code @SpringBootApplication} class of the service. */
    @AliasFor(annotation = SpringBootTest.class, attribute = "classes")
    Class<?>[] classes();
}
