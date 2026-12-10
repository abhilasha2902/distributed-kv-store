package io.github.abhilasha2902.incident.api;

import java.time.Instant;

import io.github.abhilasha2902.incident.domain.Incident;
import io.github.abhilasha2902.incident.domain.IncidentStatus;
import io.github.abhilasha2902.incident.domain.Severity;

/** What the API returns. Kept separate from the entity so the DB model can change without breaking clients. */
public record IncidentResponse(
        long id,
        String title,
        String description,
        Severity severity,
        IncidentStatus status,
        String source,
        String fingerprint,
        int occurrenceCount,
        Instant createdAt,
        Instant updatedAt,
        Instant resolvedAt) {

    public static IncidentResponse from(Incident i) {
        return new IncidentResponse(i.getId(), i.getTitle(), i.getDescription(), i.getSeverity(),
                i.getStatus(), i.getSource(), i.getFingerprint(), i.getOccurrenceCount(),
                i.getCreatedAt(), i.getUpdatedAt(), i.getResolvedAt());
    }
}
