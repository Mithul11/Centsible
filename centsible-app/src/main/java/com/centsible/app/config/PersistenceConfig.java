package com.centsible.app.config;

import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Entities and repositories live in both the app (auth, tokens) and core (ledger, idempotency). Declaring
 * the scan explicitly replaces Boot's default of "the application's package only". Kept off the
 * application class so web-layer slice tests do not try to build repositories.
 */
@Configuration(proxyBeanMethods = false)
@EntityScan(basePackages = {"com.centsible.app", "com.centsible.core"})
@EnableJpaRepositories(basePackages = {"com.centsible.app", "com.centsible.core"})
public class PersistenceConfig {
}
