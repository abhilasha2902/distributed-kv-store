package io.github.abhilasha2902.incident.error;

import io.github.abhilasha2902.incident.domain.IncidentStatus;

public class InvalidStatusTransitionException extends RuntimeException {
    public InvalidStatusTransitionException(IncidentStatus from, IncidentStatus to) {
        super("Cannot move an incident from " + from + " to " + to);
    }
}
