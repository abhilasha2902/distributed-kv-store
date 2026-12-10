package io.github.abhilasha2902.incident.error;

public class IncidentNotFoundException extends RuntimeException {
    public IncidentNotFoundException(long id) {
        super("Incident " + id + " not found");
    }
}
