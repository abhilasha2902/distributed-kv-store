package io.github.abhilasha2902.incident.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import io.github.abhilasha2902.incident.domain.Incident;
import io.github.abhilasha2902.incident.domain.IncidentService;
import io.github.abhilasha2902.incident.domain.IncidentStatus;
import io.github.abhilasha2902.incident.domain.Severity;
import io.github.abhilasha2902.incident.error.IncidentNotFoundException;
import io.github.abhilasha2902.incident.error.InvalidStatusTransitionException;
import io.github.abhilasha2902.incident.security.SecurityConfig;

/**
 * Web-layer slice test: starts only MVC (controller, validation, exception handler, security),
 * with the service replaced by a mock. Checks HTTP status codes and JSON shapes.
 */
@WebMvcTest(IncidentController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.security.api-key=test-key")
class IncidentControllerTest {

    private static final String KEY = "test-key";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private IncidentService service;

    private static Incident incident() {
        Incident incident = Incident.open("Error spike", null, Severity.HIGH, "test", "api:errors",
                Instant.parse("2026-01-15T10:00:00Z"));
        // The id is normally assigned by the database; set it by hand because nothing is saved here.
        ReflectionTestUtils.setField(incident, "id", 1L);
        return incident;
    }

    @Test
    void rejectsRequestWithoutApiKey() throws Exception {
        mvc.perform(get("/api/incidents/1")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsRequestWithWrongApiKey() throws Exception {
        mvc.perform(get("/api/incidents/1").header("X-API-Key", "wrong")).andExpect(status().isUnauthorized());
    }

    @Test
    void createReturns201WithLocationForNewIncident() throws Exception {
        when(service.openOrAttach(eq("Error spike"), any(), eq(Severity.HIGH), eq("test"), eq("api:errors")))
                .thenReturn(new IncidentService.OpenResult(incident(), true));

        mvc.perform(post("/api/incidents").header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Error spike","severity":"HIGH","source":"test","fingerprint":"api:errors"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/incidents/1"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.occurrenceCount").value(1));
    }

    @Test
    void createReturns200WhenAttachedToExistingIncident() throws Exception {
        when(service.openOrAttach(any(), any(), any(), any(), any()))
                .thenReturn(new IncidentService.OpenResult(incident(), false));

        mvc.perform(post("/api/incidents").header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Error spike","severity":"HIGH","source":"test","fingerprint":"api:errors"}
                                """))
                .andExpect(status().isOk());
    }

    @Test
    void invalidBodyReturns400WithFieldErrors() throws Exception {
        mvc.perform(post("/api/incidents").header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"","source":"test"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.errors.title").exists())
                .andExpect(jsonPath("$.errors.severity").exists());
    }

    @Test
    void unknownIncidentReturns404Problem() throws Exception {
        when(service.get(42L)).thenThrow(new IncidentNotFoundException(42L));

        mvc.perform(get("/api/incidents/42").header("X-API-Key", KEY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Incident 42 not found"));
    }

    @Test
    void invalidTransitionReturns409() throws Exception {
        when(service.changeStatus(1L, IncidentStatus.OPEN))
                .thenThrow(new InvalidStatusTransitionException(IncidentStatus.RESOLVED, IncidentStatus.OPEN));

        mvc.perform(patch("/api/incidents/1/status").header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"OPEN\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void pageSizeAboveLimitIsRejected() throws Exception {
        mvc.perform(get("/api/incidents").param("size", "1000").header("X-API-Key", KEY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("list.size: must be less than or equal to 100"));
    }

    @Test
    void healthIsPublic() throws Exception {
        // Actuator is not part of this slice, so the path is 404, but security let it through (not 401).
        mvc.perform(get("/actuator/health")).andExpect(status().isNotFound());
    }
}
