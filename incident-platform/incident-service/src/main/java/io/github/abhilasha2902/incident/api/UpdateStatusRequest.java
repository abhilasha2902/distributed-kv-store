package io.github.abhilasha2902.incident.api;

import io.github.abhilasha2902.incident.domain.IncidentStatus;
import jakarta.validation.constraints.NotNull;

public record UpdateStatusRequest(@NotNull IncidentStatus status) {
}
