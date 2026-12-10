package io.github.abhilasha2902.alertingest.api;

/** newIncident=false means the alert was attached to an incident that was already open. */
public record AlertResponse(long incidentId, boolean newIncident, int occurrenceCount) {
}
