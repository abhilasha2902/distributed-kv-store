package io.github.abhilasha2902.alertingest.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import io.github.abhilasha2902.alertingest.client.IncidentClient;
import io.github.abhilasha2902.alertingest.client.IncidentServiceUnavailableException;
import io.github.abhilasha2902.alertingest.client.NewIncident;
import io.github.abhilasha2902.alertingest.security.SecurityConfig;

@WebMvcTest(AlertController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.security.api-key=alert-key")
class AlertControllerTest {

    private static final String ALERT = """
            {"ruleName":"5xx rate","service":"Checkout","severity":"HIGH",
             "message":"5xx above 2% for 5 minutes","firedAt":"2026-01-15T10:00:00Z"}
            """;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private IncidentClient incidentClient;

    @Test
    void validAlertOpensIncidentAndReturns202() throws Exception {
        when(incidentClient.openOrAttach(any())).thenReturn(new IncidentClient.IncidentResult(5, 1, true));

        mvc.perform(post("/api/alerts").header("X-API-Key", "alert-key")
                        .contentType(MediaType.APPLICATION_JSON).content(ALERT))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.incidentId").value(5))
                .andExpect(jsonPath("$.newIncident").value(true));

        ArgumentCaptor<NewIncident> sent = ArgumentCaptor.forClass(NewIncident.class);
        verify(incidentClient).openOrAttach(sent.capture());
        assertThat(sent.getValue().title()).isEqualTo("[Checkout] 5xx rate");
        assertThat(sent.getValue().fingerprint()).isEqualTo("checkout:5xx rate");
        assertThat(sent.getValue().description()).contains("2026-01-15T10:00:00Z", "5xx above 2%");
    }

    @Test
    void missingApiKeyReturns401() throws Exception {
        mvc.perform(post("/api/alerts").contentType(MediaType.APPLICATION_JSON).content(ALERT))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(incidentClient);
    }

    @Test
    void invalidAlertReturns400() throws Exception {
        mvc.perform(post("/api/alerts").header("X-API-Key", "alert-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ruleName":"r","service":"s","severity":"URGENT"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.severity").exists())
                .andExpect(jsonPath("$.errors.firedAt").exists());
        verifyNoInteractions(incidentClient);
    }

    @Test
    void downstreamFailureReturns503() throws Exception {
        when(incidentClient.openOrAttach(any()))
                .thenThrow(new IncidentServiceUnavailableException("incident-service call failed", null));

        mvc.perform(post("/api/alerts").header("X-API-Key", "alert-key")
                        .contentType(MediaType.APPLICATION_JSON).content(ALERT))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Incident service is unavailable. Retry the alert later."));
    }
}
