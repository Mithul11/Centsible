package com.centsible.app.demo;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings for the synthetic demo data, set only in {@code application-demo.yml}.
 *
 * @param enabled  must be true (it is only set by the demo profile); the loader also requires the profile
 * @param email    the demo login; must use the reserved {@code .test} domain so it can never be a real address
 * @param password from the {@code CENTSIBLE_DEMO_PASSWORD} environment variable; never committed or logged
 * @param seed     generator seed; the same seed always produces the same data
 * @param endMonth last of the six generated months, {@code yyyy-MM}
 */
@ConfigurationProperties("centsible.demo")
public record DemoProperties(boolean enabled, String email, String password, Long seed, String endMonth) {

    @Override
    public String toString() {
        return "DemoProperties[enabled=" + enabled + ", email=" + email + ", password=<redacted>, seed=" + seed
                + ", endMonth=" + endMonth + "]";
    }
}
