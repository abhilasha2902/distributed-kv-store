package io.github.abhilasha2902.incident.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import io.github.abhilasha2902.incident.error.IncidentNotFoundException;
import io.github.abhilasha2902.incident.error.InvalidStatusTransitionException;

/** Pure unit test: the repository is a Mockito mock, so no database or Spring context is started. */
@ExtendWith(MockitoExtension.class)
class IncidentServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T10:00:00Z");

    @Mock
    private IncidentRepository repository;

    private IncidentService service;

    @BeforeEach
    void setUp() {
        service = new IncidentService(repository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void opensNewIncidentWhenNoOpenIncidentHasTheFingerprint() {
        when(repository.findByFingerprintAndStatusNot("api:errors", IncidentStatus.RESOLVED))
                .thenReturn(Optional.empty());
        when(repository.save(any(Incident.class))).thenAnswer(call -> call.getArgument(0));

        IncidentService.OpenResult result =
                service.openOrAttach("Error spike", null, Severity.HIGH, "test", "api:errors");

        assertThat(result.created()).isTrue();
        assertThat(result.incident().getStatus()).isEqualTo(IncidentStatus.OPEN);
        assertThat(result.incident().getOccurrenceCount()).isEqualTo(1);
        assertThat(result.incident().getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void attachesToExistingOpenIncidentWithSameFingerprint() {
        Incident existing = Incident.open("Error spike", null, Severity.HIGH, "test", "api:errors",
                NOW.minusSeconds(60));
        when(repository.findByFingerprintAndStatusNot("api:errors", IncidentStatus.RESOLVED))
                .thenReturn(Optional.of(existing));

        IncidentService.OpenResult result =
                service.openOrAttach("Error spike", null, Severity.HIGH, "test", "api:errors");

        assertThat(result.created()).isFalse();
        assertThat(result.incident()).isSameAs(existing);
        assertThat(existing.getOccurrenceCount()).isEqualTo(2);
        assertThat(existing.getUpdatedAt()).isEqualTo(NOW);
        verify(repository, never()).save(any());
    }

    @Test
    void incidentWithoutFingerprintIsAlwaysNew() {
        when(repository.save(any(Incident.class))).thenAnswer(call -> call.getArgument(0));

        IncidentService.OpenResult result =
                service.openOrAttach("Manual report", "seen by user", Severity.LOW, "manual", null);

        assertThat(result.created()).isTrue();
        verify(repository, never()).findByFingerprintAndStatusNot(any(), any());
    }

    @Test
    void resolvingSetsResolvedAt() {
        Incident incident = Incident.open("t", null, Severity.LOW, "s", null, NOW.minusSeconds(300));
        when(repository.findById(7L)).thenReturn(Optional.of(incident));

        service.changeStatus(7L, IncidentStatus.RESOLVED);

        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(incident.getResolvedAt()).isEqualTo(NOW);
    }

    @Test
    void rejectsInvalidTransition() {
        Incident incident = Incident.open("t", null, Severity.LOW, "s", null, NOW);
        incident.moveTo(IncidentStatus.RESOLVED, NOW);
        when(repository.findById(7L)).thenReturn(Optional.of(incident));

        assertThatThrownBy(() -> service.changeStatus(7L, IncidentStatus.OPEN))
                .isInstanceOf(InvalidStatusTransitionException.class)
                .hasMessageContaining("RESOLVED to OPEN");
    }

    @Test
    void unknownIdThrowsNotFound() {
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(99L))
                .isInstanceOf(IncidentNotFoundException.class)
                .hasMessage("Incident 99 not found");
    }
}
