package io.github.abhilasha2902.incident.api;

import io.github.abhilasha2902.incident.domain.Severity;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of POST /api/incidents. Bean Validation rejects bad input before the service sees it. */
public record CreateIncidentRequest(
        @NotBlank @Size(max = 200) String title,
        @Size(max = 2000) String description,
        @NotNull Severity severity,
        @NotBlank @Size(max = 100) String source,
        @Size(max = 200) String fingerprint) {
}
