package com.centsible.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class CentsibleApplication {

    public static void main(String[] args) {
        SpringApplication.run(CentsibleApplication.class, args);
    }
}
