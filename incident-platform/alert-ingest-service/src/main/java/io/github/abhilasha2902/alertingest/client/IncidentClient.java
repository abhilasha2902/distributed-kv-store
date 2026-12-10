package io.github.abhilasha2902.alertingest.client;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Calls incident-service over HTTP. This is the only place that knows its URL and response format. */
@Component
public class IncidentClient {

    /** The subset of incident-service's response that this service needs. Unknown JSON fields are ignored. */
    public record IncidentResult(long id, int occurrenceCount, boolean created) {}

    private record IncidentBody(long id, int occurrenceCount) {}

    private final RestClient restClient;

    public IncidentClient(RestClient incidentRestClient) {
        this.restClient = incidentRestClient;
    }

    public IncidentResult openOrAttach(NewIncident incident) {
        try {
            return post(incident);
        } catch (HttpClientErrorException.Conflict firstTry) {
            // 409: another alert for the same fingerprint created the incident a moment ago.
            // One retry will find that incident and attach to it.
            try {
                return post(incident);
            } catch (RestClientException retryFailed) {
                throw unavailable(retryFailed);
            }
        } catch (RestClientException e) {
            // Timeouts, connection refused, 5xx, or an unexpected 4xx such as a wrong API key.
            throw unavailable(e);
        }
    }

    private IncidentResult post(NewIncident incident) {
        ResponseEntity<IncidentBody> response = restClient.post()
                .uri("/api/incidents")
                .contentType(MediaType.APPLICATION_JSON)
                .body(incident)
                .retrieve()
                .toEntity(IncidentBody.class);
        IncidentBody body = response.getBody();
        if (body == null) {
            throw new RestClientException("incident-service returned an empty body");
        }
        boolean created = response.getStatusCode().isSameCodeAs(HttpStatus.CREATED);
        return new IncidentResult(body.id(), body.occurrenceCount(), created);
    }

    private static IncidentServiceUnavailableException unavailable(RestClientException cause) {
        return new IncidentServiceUnavailableException("incident-service call failed: " + cause.getMessage(), cause);
    }
}
