package com.centsible.app.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Deny by default for personal access tokens: an endpoint with only "authenticated" would accept a PAT
 * holding any scope. So every handler method must declare its scope ({@code @PreAuthorize}), be
 * {@link SessionOnly}, or be an explicit {@link PublicEndpoint}.
 */
class EndpointAuthorizationCoverageTest {

    private static final String APP_PACKAGE = "com.centsible.app";

    @Test
    void every_endpoint_declares_its_authorization() throws ClassNotFoundException {
        List<String> unguarded = new ArrayList<>();
        for (Class<?> controller : controllers()) {
            for (Method method : controller.getDeclaredMethods()) {
                if (AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class) && !isGuarded(controller, method)) {
                    unguarded.add(controller.getSimpleName() + "." + method.getName());
                }
            }
        }

        assertThat(unguarded)
                .as("Endpoints need @PreAuthorize (a scope), @SessionOnly or @PublicEndpoint")
                .isEmpty();
    }

    @Test
    void scan_finds_the_auth_controllers() throws ClassNotFoundException {
        assertThat(controllers()).extracting(Class::getSimpleName)
                .contains("AuthController", "PersonalAccessTokenController");
    }

    private static boolean isGuarded(Class<?> controller, Method method) {
        return AnnotatedElementUtils.hasAnnotation(method, PreAuthorize.class)
                || AnnotatedElementUtils.hasAnnotation(controller, PreAuthorize.class)
                || method.isAnnotationPresent(PublicEndpoint.class);
    }

    private static List<Class<?>> controllers() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        Set<BeanDefinition> candidates = scanner.findCandidateComponents(APP_PACKAGE);
        List<Class<?>> classes = new ArrayList<>();
        for (BeanDefinition candidate : candidates) {
            classes.add(Class.forName(candidate.getBeanClassName()));
        }
        return classes;
    }
}
