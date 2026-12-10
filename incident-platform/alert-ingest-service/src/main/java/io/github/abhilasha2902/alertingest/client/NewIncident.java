package io.github.abhilasha2902.alertingest.client;

/** Request body sent to incident-service's POST /api/incidents. */
public record NewIncident(String title, String description, String severity, String source, String fingerprint) {
}
