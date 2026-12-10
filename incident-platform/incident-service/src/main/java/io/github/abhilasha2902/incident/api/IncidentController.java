package io.github.abhilasha2902.incident.api;

import java.net.URI;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.abhilasha2902.incident.domain.IncidentService;
import io.github.abhilasha2902.incident.domain.IncidentService.OpenResult;
import io.github.abhilasha2902.incident.domain.IncidentStatus;
import io.github.abhilasha2902.incident.domain.Severity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@RequestMapping("/api/incidents")
@Validated
public class IncidentController {

    private final IncidentService service;

    public IncidentController(IncidentService service) {
        this.service = service;
    }

    /**
     * 201 Created + Location header when a new incident is opened;
     * 200 OK when the request was attached to an existing open incident (same fingerprint).
     */
    @PostMapping
    public ResponseEntity<IncidentResponse> create(@Valid @RequestBody CreateIncidentRequest request) {
        OpenResult result = service.openOrAttach(request.title(), request.description(),
                request.severity(), request.source(), request.fingerprint());
        IncidentResponse body = IncidentResponse.from(result.incident());
        if (result.created()) {
            return ResponseEntity.created(URI.create("/api/incidents/" + body.id())).body(body);
        }
        return ResponseEntity.ok(body);
    }

    @GetMapping("/{id}")
    public IncidentResponse get(@PathVariable long id) {
        return IncidentResponse.from(service.get(id));
    }

    @GetMapping
    public PageResponse<IncidentResponse> list(
            @RequestParam(required = false) IncidentStatus status,
            @RequestParam(required = false) Severity severity,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return PageResponse.from(service.search(status, severity, pageable).map(IncidentResponse::from));
    }

    @PatchMapping("/{id}/status")
    public IncidentResponse changeStatus(@PathVariable long id, @Valid @RequestBody UpdateStatusRequest request) {
        return IncidentResponse.from(service.changeStatus(id, request.status()));
    }
}
