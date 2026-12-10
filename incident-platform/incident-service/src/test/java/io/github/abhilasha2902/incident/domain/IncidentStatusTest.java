package io.github.abhilasha2902.incident.domain;

import static io.github.abhilasha2902.incident.domain.IncidentStatus.ACKNOWLEDGED;
import static io.github.abhilasha2902.incident.domain.IncidentStatus.OPEN;
import static io.github.abhilasha2902.incident.domain.IncidentStatus.RESOLVED;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class IncidentStatusTest {

    @ParameterizedTest(name = "{0} -> {1} allowed={2}")
    @CsvSource({
            "OPEN, ACKNOWLEDGED, true",
            "OPEN, RESOLVED, true",
            "OPEN, OPEN, false",
            "ACKNOWLEDGED, RESOLVED, true",
            "ACKNOWLEDGED, OPEN, false",
            "RESOLVED, OPEN, false",
            "RESOLVED, ACKNOWLEDGED, false",
    })
    void transitions(IncidentStatus from, IncidentStatus to, boolean allowed) {
        assertThat(from.canMoveTo(to)).isEqualTo(allowed);
    }

    @Test
    void resolvedIsFinal() {
        for (IncidentStatus next : IncidentStatus.values()) {
            assertThat(RESOLVED.canMoveTo(next)).isFalse();
        }
        assertThat(OPEN.canMoveTo(ACKNOWLEDGED)).isTrue();
    }
}
