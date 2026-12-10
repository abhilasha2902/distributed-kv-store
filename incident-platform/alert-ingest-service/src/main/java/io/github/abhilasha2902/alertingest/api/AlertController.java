package io.github.abhilasha2902.alertingest.api;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.github.abhilasha2902.alertingest.client.IncidentClient;
import io.github.abhilasha2902.alertingest.client.IncidentClient.IncidentResult;
import io.github.abhilasha2902.alertingest.client.NewIncident;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/alerts")
public class AlertController {

    static final String SOURCE = "alert-ingest";

    private final IncidentClient incidentClient;

    public AlertController(IncidentClient incidentClient) {
        this.incidentClient = incidentClient;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public AlertResponse receive(@Valid @RequestBody AlertRequest alert) {
        NewIncident incident = new NewIncident(
                "[" + alert.service() + "] " + alert.ruleName(),
                describe(alert),
                alert.severity(),
                SOURCE,
                fingerprint(alert));
        IncidentResult result = incidentClient.openOrAttach(incident);
        return new AlertResponse(result.id(), result.created(), result.occurrenceCount());
    }

    /**
     * Alerts from the same rule on the same service are the same problem, so they share a
     * fingerprint and incident-service groups them into one open incident.
     */
    static String fingerprint(AlertRequest alert) {
        return (alert.service() + ":" + alert.ruleName()).toLowerCase();
    }

    private static String describe(AlertRequest alert) {
        String text = "First fired at " + alert.firedAt();
        if (alert.message() != null && !alert.message().isBlank()) {
            text += ". " + alert.message();
        }
        return text.length() > 2000 ? text.substring(0, 2000) : text;
    }
}
