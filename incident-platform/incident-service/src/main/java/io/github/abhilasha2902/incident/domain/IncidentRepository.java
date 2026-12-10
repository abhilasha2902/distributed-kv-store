package io.github.abhilasha2902.incident.domain;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IncidentRepository extends JpaRepository<Incident, Long> {

    /** The one not-yet-resolved incident with this fingerprint, if any (a unique index guarantees at most one). */
    Optional<Incident> findByFingerprintAndStatusNot(String fingerprint, IncidentStatus status);

    /** Optional filters: a null parameter means "don't filter on this". */
    @Query("""
            select i from Incident i
            where (:status is null or i.status = :status)
              and (:severity is null or i.severity = :severity)
            """)
    Page<Incident> search(@Param("status") IncidentStatus status,
                          @Param("severity") Severity severity,
                          Pageable pageable);
}
