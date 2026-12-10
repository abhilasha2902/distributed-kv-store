# How it works: one alert, file by file

Follow one request: `POST /api/alerts` with `{"ruleName":"5xx rate","service":"checkout","severity":"HIGH",...}`.

## 1. alert-ingest-service receives it

1. **`security/ApiKeyAuthFilter`** runs first (it is registered in `SecurityConfig` before Spring's
   username/password filter). If `X-API-Key` matches `app.security.api-key`, it puts an authenticated
   token in the `SecurityContext`. If not, nothing is set, and because `SecurityConfig` says
   `anyRequest().authenticated()`, Spring Security answers 401 through the `HttpStatusEntryPoint`.
   The comparison uses `MessageDigest.isEqual`, which takes the same time whether the first or the
   last character is wrong (constant-time), so the key cannot be guessed from timing.
2. **`api/AlertController.receive`**: `@Valid` makes Spring run Bean Validation on the
   `AlertRequest` record (`@NotBlank`, `@Pattern(LOW|MEDIUM|HIGH|CRITICAL)`, `@NotNull firedAt`).
   A failure throws `MethodArgumentNotValidException`, which `ApiExceptionHandler` turns into a 400
   problem+json with an `errors` map, one entry per bad field.
3. The controller builds a `NewIncident`: title `"[checkout] 5xx rate"`, and fingerprint
   `"checkout:5xx rate"` (lower-cased `service:ruleName`). Same rule on the same service = same problem.
4. **`client/IncidentClient.openOrAttach`** calls incident-service with the `RestClient` bean from
   `IncidentClientConfig`, which already has the base URL, the `X-API-Key` header and timeouts
   (2 s connect, 5 s read, from `application.yml` through the `IncidentServiceProperties` record).
   - 201 → new incident, 200 → attached to an existing one.
   - 409 → somebody created the same incident a moment ago. Retry once; the retry attaches.
   - Anything else (timeout, connection refused, 5xx, 401) → `IncidentServiceUnavailableException`,
     which becomes a 503 with a generic message. The real cause is logged, not sent to the caller.
5. Returns **202 Accepted** with `{incidentId, newIncident, occurrenceCount}`.

## 2. incident-service handles `POST /api/incidents`

1. Same API-key filter, with its own key.
2. **`api/IncidentController.create`** validates `CreateIncidentRequest` and calls the service.
3. **`domain/IncidentService.openOrAttach`** runs in one `@Transactional` transaction:
   - `repository.findByFingerprintAndStatusNot(fp, RESOLVED)`: Spring Data generates the SQL from the
     method name.
   - Found → `incident.recordOccurrence(now)`. No `save()` call is needed: the entity is *managed*
     (loaded in this transaction), so Hibernate's dirty checking writes the change at commit.
   - Not found → `repository.save(Incident.open(...))` → `INSERT`.
4. The controller maps the entity to `IncidentResponse` (a record, so the JSON does not change if the
   table does) and returns 201 + `Location: /api/incidents/{id}`, or 200.

## 3. The database

`src/main/resources/db/migration/V1__create_incidents.sql` is run by **Flyway** at startup, once;
Flyway records it in `flyway_schema_history`. Hibernate is set to `ddl-auto: validate`, so it never
changes the schema; it only fails startup if the entity and the table disagree.

Key pieces of the schema:
- `CHECK` constraints on `severity` and `status`, so bad values cannot get in even by direct SQL.
- `ux_incidents_open_fingerprint`: a **partial unique index**,
  `UNIQUE (fingerprint) WHERE fingerprint IS NOT NULL AND status <> 'RESOLVED'`.
  It is the real guarantee behind de-duplication. The "find, then insert" in Java is not atomic: two
  requests can both find nothing and both insert. The index makes the second insert fail; the
  `GlobalExceptionHandler` maps `DataIntegrityViolationException` to 409, and the client retries.
- `ix_incidents_status_created_at (status, created_at DESC)` serves the list endpoint.
- `version` column + `@Version` on the entity: **optimistic locking**. Hibernate adds
  `WHERE version = ?` to every update; if another request changed the row first, zero rows match and
  Hibernate throws, which becomes a 409.

## 4. Status changes: `PATCH /api/incidents/{id}/status`

`IncidentStatus.canMoveTo` holds the rules in one place (`OPEN→ACKNOWLEDGED|RESOLVED`,
`ACKNOWLEDGED→RESOLVED`). The service checks it and throws `InvalidStatusTransitionException` (409);
the entity checks it again in `moveTo`, so no other code path can put an incident in a bad state.
Resolving sets `resolvedAt`.

## 5. Listing: `GET /api/incidents?status=OPEN&severity=HIGH&page=0&size=20`

- `@Validated` on the controller enables `@Min/@Max` on the query parameters (`size` 1..100);
  violations throw `ConstraintViolationException` → 400.
- `IncidentRepository.search` is a JPQL query where a `null` parameter means "no filter".
- `PageRequest.of(page, size, Sort.by(DESC, "createdAt"))` → Spring Data adds `LIMIT/OFFSET` and a
  `COUNT` query. `PageResponse` is a small record instead of serialising Spring's `Page` directly.

## 6. Time

`IncidentServiceApplication` defines a `Clock` bean. The service uses `clock.instant()` instead of
`Instant.now()`, so `IncidentServiceTest` can pass `Clock.fixed(...)` and assert exact timestamps.

## 7. Running it

- **Dockerfile** (both services): stage 1 uses a Maven image to build the jar; stage 2 copies only the jar
  into a JRE image and runs it as a non-root user. The final image has no Maven or source code.
- **docker-compose.yml**: Postgres with a `pg_isready` healthcheck; incident-service waits for
  `service_healthy`; alert-ingest-service reaches incident-service at `http://incident-service:8081`
  (compose DNS). Config comes from environment variables, which `application.yml` reads with
  `${NAME:default}`.
- **CI**: job 1 runs all tests (Testcontainers uses the runner's Docker); job 2 builds the images,
  starts the stack and runs `scripts/smoke-test.sh`.
