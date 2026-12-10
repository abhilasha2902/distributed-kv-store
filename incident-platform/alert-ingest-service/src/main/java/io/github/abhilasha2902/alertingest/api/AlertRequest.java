package io.github.abhilasha2902.alertingest.api;

import java.time.Instant;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * An alert as a monitoring tool would send it (for example a threshold rule in a log search tool).
 * severity is kept as a string here and checked with a pattern, because this service
 * does not own the Severity type: incident-service does.
 */
public record AlertRequest(
        @NotBlank @Size(max = 100) String ruleName,
        @NotBlank @Size(max = 80) String service,
        @NotBlank @Pattern(regexp = "LOW|MEDIUM|HIGH|CRITICAL") String severity,
        @Size(max = 2000) String message,
        @NotNull Instant firedAt) {
}
