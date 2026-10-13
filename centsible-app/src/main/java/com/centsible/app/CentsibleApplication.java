package com.centsible.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Scans core too, so its services and the ledger/idempotency components are wired here. */
@SpringBootApplication(scanBasePackages = {"com.centsible.app", "com.centsible.core"})
@ConfigurationPropertiesScan
public class CentsibleApplication {

    public static void main(String[] args) {
        SpringApplication.run(CentsibleApplication.class, args);
    }
}
