package io.github.abhilasha2902.incident.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * JPA entity mapped to the "incidents" table. The table itself is created by
 * Flyway (db/migration/V1__create_incidents.sql); Hibernate only validates it.
 */
@Entity
@Table(name = "incidents")
public class Incident {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(length = 2000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Severity severity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private IncidentStatus status;

    @Column(nullable = false, length = 100)
    private String source;

    /** Same fingerprint = same underlying problem. Used to de-duplicate repeated alerts. */
    @Column(length = 200)
    private String fingerprint;

    @Column(name = "occurrence_count", nullable = false)
    private int occurrenceCount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    /** Optimistic locking: two concurrent updates to one row cannot silently overwrite each other. */
    @Version
    private long version;

    protected Incident() {
        // required by JPA
    }

    public static Incident open(String title, String description, Severity severity,
                                String source, String fingerprint, Instant now) {
        Incident incident = new Incident();
        incident.title = title;
        incident.description = description;
        incident.severity = severity;
        incident.source = source;
        incident.fingerprint = fingerprint;
        incident.status = IncidentStatus.OPEN;
        incident.occurrenceCount = 1;
        incident.createdAt = now;
        incident.updatedAt = now;
        return incident;
    }

    /** Called when the same alert fires again while this incident is still open. */
    public void recordOccurrence(Instant now) {
        occurrenceCount++;
        updatedAt = now;
    }

    /** Moves the incident to a new status, or throws if the move is not allowed. */
    public void moveTo(IncidentStatus next, Instant now) {
        if (!status.canMoveTo(next)) {
            throw new IllegalStateException("Cannot move incident " + id + " from " + status + " to " + next);
        }
        status = next;
        updatedAt = now;
        if (next == IncidentStatus.RESOLVED) {
            resolvedAt = now;
        }
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public Severity getSeverity() { return severity; }
    public IncidentStatus getStatus() { return status; }
    public String getSource() { return source; }
    public String getFingerprint() { return fingerprint; }
    public int getOccurrenceCount() { return occurrenceCount; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public long getVersion() { return version; }
}
