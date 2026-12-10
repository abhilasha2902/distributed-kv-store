package io.github.abhilasha2902.alertingest;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

// No username/password users: callers authenticate with an API key (see security/ApiKeyAuthFilter).
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class AlertIngestApplication {

    public static void main(String[] args) {
        SpringApplication.run(AlertIngestApplication.class, args);
    }
}
