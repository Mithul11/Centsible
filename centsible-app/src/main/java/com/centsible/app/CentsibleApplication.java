package com.centsible.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Scans core (services, ledger, idempotency) and tools (FinanceTools) too, so they are wired here. */
@SpringBootApplication(scanBasePackages = {"com.centsible.app", "com.centsible.core", "com.centsible.tools"})
@ConfigurationPropertiesScan
public class CentsibleApplication {

    public static void main(String[] args) {
        SpringApplication.run(CentsibleApplication.class, args);
    }
}
