package io.github.abhilasha2902.incident.domain;

/**
 * Lifecycle of an incident. The allowed moves are:
 * OPEN -> ACKNOWLEDGED -> RESOLVED, and OPEN -> RESOLVED directly.
 * RESOLVED is final: a repeat of the same problem opens a new incident.
 */
public enum IncidentStatus {
    OPEN, ACKNOWLEDGED, RESOLVED;

    public boolean canMoveTo(IncidentStatus next) {
        return switch (this) {
            case OPEN -> next == ACKNOWLEDGED || next == RESOLVED;
            case ACKNOWLEDGED -> next == RESOLVED;
            case RESOLVED -> false;
        };
    }
}
