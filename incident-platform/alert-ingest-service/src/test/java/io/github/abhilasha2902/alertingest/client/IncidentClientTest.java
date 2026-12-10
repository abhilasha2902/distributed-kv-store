package io.github.abhilasha2902.alertingest.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.twice;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Tests the HTTP client against a fake incident-service (MockRestServiceServer).
 * No network and no Spring context: the RestClient is built by hand.
 */
class IncidentClientTest {

    private static final String URL = "http://incident-service/api/incidents";
    private static final NewIncident INCIDENT =
            new NewIncident("[checkout] 5xx rate", "desc", "HIGH", "alert-ingest", "checkout:5xx rate");
    private static final String BODY = """
            {"id": 12, "occurrenceCount": 3, "status": "OPEN", "title": "ignored field"}
            """;

    private MockRestServiceServer server;
    private IncidentClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://incident-service")
                .defaultHeader("X-API-Key", "k");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new IncidentClient(builder.build());
    }

    @Test
    void sendsApiKeyAndBodyAndMaps201AsCreated() {
        server.expect(once(), requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-API-Key", "k"))
                .andExpect(jsonPath("$.fingerprint").value("checkout:5xx rate"))
                .andExpect(jsonPath("$.severity").value("HIGH"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(BODY));

        IncidentClient.IncidentResult result = client.openOrAttach(INCIDENT);

        assertThat(result).isEqualTo(new IncidentClient.IncidentResult(12, 3, true));
        server.verify();
    }

    @Test
    void maps200AsAttachedToExistingIncident() {
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));

        assertThat(client.openOrAttach(INCIDENT).created()).isFalse();
    }

    @Test
    void retriesOnceOn409() {
        server.expect(once(), requestTo(URL)).andRespond(withStatus(HttpStatus.CONFLICT));
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));

        IncidentClient.IncidentResult result = client.openOrAttach(INCIDENT);

        assertThat(result.id()).isEqualTo(12);
        server.verify();
    }

    @Test
    void givesUpAfterSecond409() {
        server.expect(twice(), requestTo(URL)).andRespond(withStatus(HttpStatus.CONFLICT));

        assertThatThrownBy(() -> client.openOrAttach(INCIDENT))
                .isInstanceOf(IncidentServiceUnavailableException.class);
        server.verify();
    }

    @Test
    void serverErrorBecomesUnavailableWithoutRetry() {
        server.expect(once(), requestTo(URL)).andRespond(withServerError());

        assertThatThrownBy(() -> client.openOrAttach(INCIDENT))
                .isInstanceOf(IncidentServiceUnavailableException.class)
                .hasMessageContaining("500");
        server.verify();
    }

    @Test
    void wrongApiKeyIsReportedAsUnavailable() {
        server.expect(once(), requestTo(URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> client.openOrAttach(INCIDENT))
                .isInstanceOf(IncidentServiceUnavailableException.class)
                .hasMessageContaining("401");
    }
}
