package io.github.abhilasha2902.incident.domain;

import java.time.Clock;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.github.abhilasha2902.incident.error.IncidentNotFoundException;
import io.github.abhilasha2902.incident.error.InvalidStatusTransitionException;

/** Business rules for incidents. Controllers stay thin and call this class. */
@Service
public class IncidentService {

    private final IncidentRepository repository;
    private final Clock clock;

    public IncidentService(IncidentRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Result of {@link #openOrAttach}: the incident and whether it was newly created. */
    public record OpenResult(Incident incident, boolean created) {}

    /**
     * Opens a new incident, unless an unresolved incident with the same fingerprint already
     * exists. In that case the existing one is returned with its occurrence count increased.
     */
    @Transactional
    public OpenResult openOrAttach(String title, String description, Severity severity,
                                   String source, String fingerprint) {
        if (fingerprint != null) {
            Optional<Incident> existing =
                    repository.findByFingerprintAndStatusNot(fingerprint, IncidentStatus.RESOLVED);
            if (existing.isPresent()) {
                Incident incident = existing.get();
                incident.recordOccurrence(clock.instant());
                return new OpenResult(incident, false);
            }
        }
        Incident created = repository.save(
                Incident.open(title, description, severity, source, fingerprint, clock.instant()));
        return new OpenResult(created, true);
    }

    @Transactional(readOnly = true)
    public Incident get(long id) {
        return repository.findById(id).orElseThrow(() -> new IncidentNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public Page<Incident> search(IncidentStatus status, Severity severity, Pageable pageable) {
        return repository.search(status, severity, pageable);
    }

    @Transactional
    public Incident changeStatus(long id, IncidentStatus next) {
        Incident incident = get(id);
        if (!incident.getStatus().canMoveTo(next)) {
            throw new InvalidStatusTransitionException(incident.getStatus(), next);
        }
        incident.moveTo(next, clock.instant());
        // No explicit save(): the entity is managed, so JPA flushes the change on commit.
        return incident;
    }
}
