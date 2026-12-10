package io.github.abhilasha2902.alertingest.client;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Bound from the "incident-service.*" keys in application.yml. */
@ConfigurationProperties(prefix = "incident-service")
public record IncidentServiceProperties(String baseUrl, String apiKey, Duration connectTimeout, Duration readTimeout) {
}
