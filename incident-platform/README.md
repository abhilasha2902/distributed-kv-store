# Incident Platform: two Spring Boot microservices

A small, complete Java 17 / Spring Boot 3.5 system that turns monitoring alerts into incidents.
It is deliberately small so that every file can be explained.

```
 monitoring tool                alert-ingest-service (8082)            incident-service (8081)          PostgreSQL 16
 (e.g. a log-search  ──POST──▶  validates alert, builds a   ──POST──▶  REST API, business rules,  ──JPA──▶  incidents table
  threshold alert)   /api/alerts fingerprint, calls incident /api/incidents de-duplication, status       (schema by Flyway)
                     X-API-Key   service with timeouts+retry  X-API-Key   lifecycle, paging
```

| Service | Owns | Main endpoints |
| --- | --- | --- |
| `incident-service` | The `incidents` table (only this service touches it) | `POST /api/incidents`, `GET /api/incidents/{id}`, `GET /api/incidents?status=&severity=&page=&size=`, `PATCH /api/incidents/{id}/status` |
| `alert-ingest-service` | Nothing persistent (stateless) | `POST /api/alerts` |

Both expose `GET /actuator/health` without a key. Everything else needs the `X-API-Key` header.

## What it does

- **Open or attach.** An alert's fingerprint is `service:ruleName`. If an unresolved incident with that
  fingerprint exists, the alert is attached to it (`occurrenceCount` goes up, HTTP 200). Otherwise a new
  incident is opened (HTTP 201 with a `Location` header).
- **Race-safe de-duplication.** A partial unique index in PostgreSQL allows only one unresolved incident per
  fingerprint. If two alerts race, the second insert fails, incident-service returns 409, and
  alert-ingest-service retries once and attaches.
- **Status lifecycle.** `OPEN → ACKNOWLEDGED → RESOLVED` (or `OPEN → RESOLVED`). Anything else is 409.
  `RESOLVED` is final; the next alert with that fingerprint opens a new incident.
- **Consistent errors.** All errors are RFC 9457 `application/problem+json` (400 with per-field errors,
  401, 404, 409, 503).
- **Resilient service-to-service call.** Connect and read timeouts, one retry on 409 only, and a 503 back
  to the alert sender when incident-service is down.
- **Optimistic locking** (`@Version`) so two concurrent status updates cannot overwrite each other.

## Tech

Java 17, Spring Boot 3.5 (Web, Data JPA / Hibernate, Validation, Security, Actuator), PostgreSQL 16,
Flyway, Spring `RestClient`, JUnit 5, Mockito, MockMvc, `MockRestServiceServer`, Testcontainers,
Docker (multi-stage builds), Docker Compose, GitHub Actions.

## Run it

You need Docker. Java 17+ is only needed to run the tests outside Docker.

```bash
cd incident-platform
docker compose up --build -d          # Postgres + both services
./scripts/smoke-test.sh               # sends an alert twice, checks it became one incident
docker compose down -v                # stop and delete the data volume
```

Try it by hand:

```bash
curl -X POST localhost:8082/api/alerts -H 'X-API-Key: dev-alert-key' -H 'Content-Type: application/json' \
  -d '{"ruleName":"5xx rate","service":"checkout","severity":"HIGH","message":"5xx above 2%","firedAt":"2026-01-15T10:00:00Z"}'

curl 'localhost:8081/api/incidents?status=OPEN' -H 'X-API-Key: dev-incident-key'

curl -X PATCH localhost:8081/api/incidents/1/status -H 'X-API-Key: dev-incident-key' \
  -H 'Content-Type: application/json' -d '{"status":"RESOLVED"}'
```

The `dev-*` keys are local defaults. Set `INCIDENT_API_KEY` and `ALERT_API_KEY` to change them.

## Tests

```bash
cd incident-platform
./mvnw verify      # needs Docker running, for the Testcontainers PostgreSQL test
```

40 tests in total:

| Test class | Kind | What it proves |
| --- | --- | --- |
| `IncidentStatusTest` (8) | Plain unit | Allowed and forbidden status moves |
| `IncidentServiceTest` (6) | Unit, Mockito mock repository, fixed `Clock` | Open vs attach, resolve sets `resolvedAt`, invalid move, not found |
| `IncidentControllerTest` (9) | `@WebMvcTest` slice | 401 without/wrong key, 201 + Location, 200 on attach, 400 field errors, 404, 409, page size limit |
| `IncidentApiIntegrationTest` (7) | `@SpringBootTest` + Testcontainers PostgreSQL | Flyway ran, de-dup end to end, reopen rejected, unique index blocks a duplicate insert, filters and paging, health is public |
| `IncidentClientTest` (6) | `MockRestServiceServer` | API key and JSON sent, 201 vs 200 mapping, retry once on 409, 5xx and 401 become "unavailable" |
| `AlertControllerTest` (4) | `@WebMvcTest` slice | 202 and the fingerprint/title sent downstream, 401, 400, 503 |

CI (`.github/workflows/incident-platform.yml`) runs `./mvnw verify`, then builds the Docker images,
starts the compose stack and runs the smoke test.

## Where to read next

- [docs/how-it-works.md](docs/how-it-works.md): a walk through one request, file by file
- [docs/interview-questions.md](docs/interview-questions.md): likely questions with short answers

## Known limits (honest list)

- One shared API key per service, no users or roles. JWT/OAuth2 would be the next step for user-facing APIs.
- No message broker: alert-ingest calls incident-service synchronously over HTTP. If incident-service is down,
  the alert sender must retry (it gets a 503). A queue (Kafka/RabbitMQ) or an outbox would remove that coupling.
- No service discovery or API gateway: compose service names are used as hostnames.
- No load tests or performance numbers have been measured.
