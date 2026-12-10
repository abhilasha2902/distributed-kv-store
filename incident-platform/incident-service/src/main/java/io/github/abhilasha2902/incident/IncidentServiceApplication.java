package io.github.abhilasha2902.incident;

import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.Bean;

// No username/password users: callers authenticate with an API key (see security/ApiKeyAuthFilter).
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class IncidentServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(IncidentServiceApplication.class, args);
    }

    /** One clock for the whole app, so tests can pin "now" to a fixed instant. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
