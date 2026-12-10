package io.github.abhilasha2902.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import io.github.abhilasha2902.incident.api.IncidentResponse;
import io.github.abhilasha2902.incident.api.PageResponse;

/**
 * Full stack: real HTTP server, Spring Security, JPA, Flyway migrations and a real PostgreSQL 16
 * started in Docker by Testcontainers. @ServiceConnection points the datasource at that container.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.security.api-key=it-key")
@Testcontainers
class IncidentApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanTable() {
        jdbc.execute("TRUNCATE incidents");
    }

    private HttpHeaders headers() {
        HttpHeaders h = new HttpHeaders();
        h.set("X-API-Key", "it-key");
        return h;
    }

    private ResponseEntity<IncidentResponse> create(String fingerprint) {
        Map<String, Object> body = Map.of("title", "Error spike", "severity", "HIGH",
                "source", "it", "fingerprint", fingerprint);
        return rest.postForEntity("/api/incidents", new HttpEntity<>(body, headers()), IncidentResponse.class);
    }

    private ResponseEntity<IncidentResponse> setStatus(long id, String status) {
        return rest.exchange("/api/incidents/" + id + "/status", HttpMethod.PATCH,
                new HttpEntity<>(Map.of("status", status), headers()), IncidentResponse.class);
    }

    @Test
    void flywayCreatedTheSchema() {
        Integer applied = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where success", Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void repeatedAlertIsDeduplicatedUntilResolved() {
        ResponseEntity<IncidentResponse> first = create("api:errors");
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long id = first.getBody().id();

        ResponseEntity<IncidentResponse> second = create("api:errors");
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody().id()).isEqualTo(id);
        assertThat(second.getBody().occurrenceCount()).isEqualTo(2);

        assertThat(setStatus(id, "ACKNOWLEDGED").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<IncidentResponse> resolved = setStatus(id, "RESOLVED");
        assertThat(resolved.getBody().resolvedAt()).isNotNull();

        // Once resolved, the same fingerprint opens a brand new incident.
        ResponseEntity<IncidentResponse> third = create("api:errors");
        assertThat(third.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(third.getBody().id()).isNotEqualTo(id);
    }

    @Test
    void resolvedIncidentCannotBeReopened() {
        long id = create("db:slow").getBody().id();
        setStatus(id, "RESOLVED");

        ResponseEntity<String> reopen = rest.exchange("/api/incidents/" + id + "/status", HttpMethod.PATCH,
                new HttpEntity<>(Map.of("status", "OPEN"), headers()), String.class);

        assertThat(reopen.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(reopen.getHeaders().getContentType()).hasToString("application/problem+json");
        assertThat(reopen.getBody()).contains("Cannot move an incident from RESOLVED to OPEN");
    }

    @Test
    void databaseRejectsSecondOpenIncidentWithSameFingerprint() {
        create("api:errors");
        // Simulate the race the service cannot see: a direct second insert must fail on the partial unique index.
        assertThatThrownBy(() -> jdbc.update("""
                insert into incidents (title, severity, status, source, fingerprint, created_at, updated_at)
                values ('dup', 'HIGH', 'OPEN', 'it', 'api:errors', now(), now())
                """)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void listFiltersByStatusAndSeverity() {
        create("a");
        long b = create("b").getBody().id();
        create("c");
        setStatus(b, "RESOLVED");

        ResponseEntity<PageResponse<IncidentResponse>> open = rest.exchange(
                "/api/incidents?status=OPEN&severity=HIGH&size=10", HttpMethod.GET,
                new HttpEntity<>(headers()), new ParameterizedTypeReference<>() {});

        assertThat(open.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(open.getBody().totalItems()).isEqualTo(2);
        assertThat(open.getBody().items()).allMatch(i -> i.status().name().equals("OPEN"));

        ResponseEntity<PageResponse<IncidentResponse>> all = rest.exchange(
                "/api/incidents", HttpMethod.GET,
                new HttpEntity<>(headers()), new ParameterizedTypeReference<>() {});
        assertThat(all.getBody().totalItems()).isEqualTo(3);
    }

    @Test
    void healthEndpointIsPublicAndUp() {
        ResponseEntity<String> health = rest.getForEntity("/actuator/health", String.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("UP");
    }

    @Test
    void requestsWithoutKeyAreRejected() {
        assertThat(rest.getForEntity("/api/incidents", String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}
