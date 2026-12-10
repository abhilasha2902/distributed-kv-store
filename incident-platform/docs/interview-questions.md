# Likely interview questions, with short answers

Answers are about *this* code. Point at the file when you answer.

## Microservices and design

**Why two services and not one?**
They have different jobs and different failure modes. incident-service owns the data and the rules.
alert-ingest-service is a stateless adapter for outside tools: its input format can change, or it can
be scaled for alert bursts, without touching the incident data. Each has its own build, image and
config. For a project this size one service would also be fine; I split it to practice the
service-to-service parts (auth between services, timeouts, retries, error mapping).

**How do the services communicate?**
Synchronous REST with Spring's `RestClient` (`IncidentClient`). The base URL and API key come from
config, so in Docker Compose it is `http://incident-service:8081`.

**What happens if incident-service is down?**
The call fails within the timeout (2 s connect, 5 s read). `IncidentClient` throws
`IncidentServiceUnavailableException`; the handler returns 503, so the sender knows to retry later.
Next steps would be a circuit breaker (Resilience4j) so we stop calling a dead service, or a queue
(Kafka/RabbitMQ) so alerts are buffered instead of rejected.

**Why retry only on 409 and not on 500?**
409 here has one meaning: a concurrent request created the same incident. Retrying is safe and will
succeed. Retrying a 500 or a timeout blindly can make an overloaded service worse, and a timeout may
mean the first request actually succeeded. (This endpoint is idempotent per fingerprint, so a retry
would only increase `occurrenceCount`, but I kept the rule simple.)

**Why does each service have its own database (or none)?**
"Database per service": only incident-service reads or writes `incidents`. Others go through its API,
so the table can change without breaking anyone.

## Spring Boot

**What does `@SpringBootApplication` do?**
`@Configuration` + `@EnableAutoConfiguration` + `@ComponentScan`. Auto-configuration creates the
`DataSource`, `EntityManager`, Flyway, Jackson, Tomcat etc. based on the jars on the classpath and on
properties. I excluded `UserDetailsServiceAutoConfiguration` because there are no username/password users.

**Constructor injection vs `@Autowired` on fields?**
I use constructor injection everywhere: dependencies are `final`, the class cannot exist half-built,
and tests can just call `new IncidentService(mockRepo, fixedClock)`.

**How does configuration work?**
`application.yml` with `${ENV_VAR:default}` placeholders. `@Value` for one value (API key),
`@ConfigurationProperties` record (`IncidentServiceProperties`) for a group of values. Docker Compose
sets the environment variables.

**How is validation done?**
Bean Validation annotations on request records + `@Valid` on the `@RequestBody`. For query parameters,
`@Validated` on the controller class enables `@Min`/`@Max`. Errors are turned into 400 responses in the
`@RestControllerAdvice`.

**How is error handling done?**
One `@RestControllerAdvice` per service maps exceptions to `ProblemDetail` (RFC 9457
problem+json): not found → 404, invalid transition / unique-index conflict / optimistic-lock failure → 409,
validation → 400, downstream down → 503. Controllers never build error responses themselves.

## Spring Data JPA, Hibernate, PostgreSQL, Flyway

**Why Flyway and `ddl-auto: validate` instead of `ddl-auto: update`?**
Schema changes are versioned SQL files that are reviewed and run the same way in every environment.
`update` can't do renames or data migrations safely, and it changes production without review.
`validate` still catches entity/table mismatches at startup.

**Why didn't you call `save()` after changing the status?**
The entity was loaded inside a `@Transactional` method, so it is managed. Hibernate's dirty checking
compares it with the loaded snapshot at commit and issues the `UPDATE`.

**What is `@Transactional(readOnly = true)` for?**
It tells Spring and Hibernate no writes are expected: Hibernate skips dirty checking (flush mode
manual), and the intent is clear to readers.

**How do you stop duplicate incidents if two alerts arrive at the same time?**
The Java "find, then insert" is not atomic. The real guarantee is the partial unique index
`UNIQUE (fingerprint) WHERE status <> 'RESOLVED'`. The second insert fails, that becomes 409, and the
client retries once and attaches. `IncidentApiIntegrationTest.databaseRejectsSecondOpenIncidentWithSameFingerprint`
proves the index works on real PostgreSQL.

**Why a partial index and not a normal unique index on fingerprint?**
Resolved incidents keep their fingerprint for history, and the same problem can happen again next
week. Only *unresolved* incidents must be unique.

**What is `@Version`?**
Optimistic locking. Each update includes `WHERE version = ?` and increments it. If two people resolve
and acknowledge at the same time, the second update matches zero rows, Hibernate throws
`ObjectOptimisticLockingFailureException`, and we return 409 instead of silently losing a write.
Pessimistic locking (`SELECT ... FOR UPDATE`) would block instead; it is not needed for rare conflicts.

**What is the N+1 problem? Do you have it?**
Loading N parents and then one extra query per parent for a lazy relation. This model has a single
table with no relations, so no. If comments were added as a `@OneToMany`, I'd use a fetch join or
`@EntityGraph` on the list query.

**Why `open-in-view: false`?**
With it on, the DB session stays open during JSON rendering, so lazy loading can fire hidden queries
from the web layer. Off makes all DB access happen inside the service's transactions.

**How does paging work?**
`PageRequest.of(page, size, sort)` → Spring Data adds `LIMIT/OFFSET` and runs a `COUNT` query.
For very deep pages, keyset (cursor) pagination on `(created_at, id)` would be faster.

## Security

**How are requests authenticated?**
A `OncePerRequestFilter` in the Spring Security chain checks `X-API-Key`. Health is public; everything
else needs authentication. Sessions are stateless and CSRF is off, because there are no cookies:
CSRF attacks rely on the browser sending cookies automatically.

**Why API keys and not JWT?**
Callers are other services, not users, so there are no logins, roles or expiring tokens to model.
An API key per service is simple and enough here. For user-facing APIs I'd use OAuth2/JWT with Spring
Security's resource server support (validate signature, expiry and scopes on every request).

**Why `MessageDigest.isEqual` and not `equals`?**
`String.equals` returns at the first wrong character, so response time can leak how much of the key is
right. `MessageDigest.isEqual` compares in constant time.

**Where are secrets kept?**
Environment variables (`INCIDENT_API_KEY`, `ALERT_API_KEY`, `DB_PASSWORD`). The defaults in
`application.yml` are for local development only. In production: a secret manager or Kubernetes secrets.

## Testing

**What kinds of tests are there and why?**
Pyramid: plain unit tests (status rules), Mockito unit tests for the service (fast, no Spring),
`@WebMvcTest` slices for HTTP behaviour (status codes, JSON, security, validation) with the service
mocked, `MockRestServiceServer` for the HTTP client, and one Testcontainers integration test that runs
the whole app against real PostgreSQL. 40 tests in total.

**Why Testcontainers instead of H2?**
The features that matter here are PostgreSQL-specific: the partial unique index, `TIMESTAMPTZ`,
`GENERATED ... AS IDENTITY`, the Flyway migration itself. H2 would not test those. `@ServiceConnection`
points Spring's datasource at the container automatically.

**`@MockitoBean` vs `@Mock`?**
`@Mock` (with `MockitoExtension`) is a plain Mockito mock in a plain unit test. `@MockitoBean` replaces a
bean inside a Spring test context (here, the service inside the `@WebMvcTest` slice). It replaces the
older `@MockBean`.

**How do you test code that uses the current time?**
Inject a `Clock` bean; tests pass `Clock.fixed(...)`.

## Docker and CI

**Why a multi-stage Dockerfile?**
The build stage has Maven and the source; the runtime stage has only a JRE and the jar, so the image is
smaller and has less attack surface. It also runs as a non-root user.

**How does incident-service wait for the database in Compose?**
Postgres has a `pg_isready` healthcheck and incident-service uses `depends_on: condition: service_healthy`.

**What does CI do?**
On changes under `incident-platform/`: run `./mvnw verify` (all tests, including Testcontainers), then
build the images, start the stack with Compose, and run the end-to-end smoke test.

## "What would you improve next?"

- Resilience4j circuit breaker and retry with backoff on the client.
- Make alert delivery asynchronous with a queue, or a transactional outbox, so alerts are never lost.
- OAuth2/JWT for user-facing access, with roles (viewer vs responder).
- OpenAPI docs (springdoc), structured JSON logs with a correlation id passed between services,
  Micrometer metrics.
- Kubernetes manifests with liveness/readiness probes on `/actuator/health`.
