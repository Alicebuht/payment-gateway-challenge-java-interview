# Design decisions and assumptions

Status: P1-P5 models, validation, bank integration, payment creation/retrieval, safe HTTP
error contracts, and runnable demonstration documentation are implemented. See
[progress](progress.md) for final verification, environment details, and the next task.
These decisions resolve gaps in the supplied assignment. They are not additional requirements
from Checkout.com. Change a decision when the requirements or evidence warrant it, and update
its tests and documentation together. A separate approval ceremony is not needed for each choice.

Keep this as a short decision log. For a substantial new choice, record the context, decision,
reason, and consequence here; separate ADR files are unnecessary at the current project size.

## D1 - Extend the existing application

Use Java 17, the checked-in Gradle wrapper, Spring MVC, the configured `RestTemplate`,
constructor injection, and the existing controller/service/repository structure. Add a small
bank client and Jakarta Bean Validation. Keep the provided framework versions for this task
unless a concrete compatibility or security issue requires a change.

Reason: the starter already supplies the needed HTTP, testing, and OpenAPI capabilities.
The assessment rewards maintainability; additional frameworks and generic abstractions
would add work without meeting another requirement.

Consequence: no additional database, repository interface hierarchy, reactive stack, or
resilience framework. A single thread-safe in-memory repository is enough.

## D2 - Gateway HTTP and JSON contract

Preserve the starter's `GET /payment/{id}` and add `POST /payment`. The bank's separate route
remains `/payments`. `@RestController("api")` in the starter names a bean; it does not add
an `/api` route prefix.

Both gateway mappings produce `application/json`. Missing `Accept`, JSON, and wildcard
requests are supported. Incompatible response formats return 406 during handler selection,
before validation, ID conversion, repository access, or bank calls. See [D15](#d15---p4-lookup-negotiation-and-request-logging)
for the retrieval error-handling reason and logging guards.

Keep snake_case on input and the starter's camelCase response fields. The assignment does
not mandate routes or naming. Retaining the existing retrieval contract limits unrelated
changes; `cardNumberLastFour` changes to a string to preserve leading zeroes.

Example input (expiry is illustrative and must be future at execution time):

```json
{
  "card_number": "2222405343240001",
  "expiry_month": 12,
  "expiry_year": 2030,
  "currency": "GBP",
  "amount": 100,
  "cvv": "012"
}
```

POST returns HTTP 201 and `Location: /payment/{id}` for both bank-authorized and
bank-declined payments, because each produces a retrievable gateway record. GET returns
HTTP 200 with the same shape. A gateway-generated UUID is independent of the bank code.

```json
{
  "id": "f92d6b7b-30e6-40b6-b0a2-65c446d1aac2",
  "status": "Authorized",
  "cardNumberLastFour": "0001",
  "expiryMonth": 12,
  "expiryYear": 2030,
  "currency": "GBP",
  "amount": 100
}
```

Only `Authorized` and `Declined` are stored payment statuses. A rejection is an unsuccessful
creation attempt and has no payment ID or retrieval record.

## D3 - Validation boundaries

- Card number and CVV must be JSON strings matching ASCII `[0-9]` with lengths 14-19
  and 3-4 respectively. Preserve leading zeroes. Do not trim, remove separators, run a
  Luhn check, or add card-brand restrictions; those rules are absent from the assignment.
- Require integer JSON tokens for expiry month/year and amount. Disable fractional-to-integer
  and string-to-number coercion for these fields, and numeric-to-string coercion for PAN/CVV.
  Use nullable input fields so omission and null cannot silently become zero.
- Reject additional JSON values or garbage following the request object. Trailing JSON
  whitespace is allowed. The shared mapper enables `FAIL_ON_TRAILING_TOKENS` so validation
  cannot accept a valid first object while silently ignoring the rest of the document.
- Accept exactly `GBP`, `USD`, and `EUR`, case-sensitive. This is the chosen three-code
  allowlist; do not accept every currency recognized by the JDK.
- Interpret the expiry requirement literally: `YearMonth(expiry)` must be strictly after
  `YearMonth.now(clock)`. Reject the current month; allow a later month in the current year.
  Use a UTC `Clock` bean and fixed clocks in tests. Reject invalid or unrepresentable years
  as client errors. P2 additionally caps the year at 9999 to fit the bank's four-digit year
  format. This assumption excludes cards expiring in the current month.
- Choose strictly positive amounts representable by Java `long` (1 to 9223372036854775807)
  in minor units. No decimal conversion or floating-point arithmetic is needed. Positivity
  and the upper bound are assumptions: the assignment specifies only a required integer.

Reason: explicit boundaries keep behavior deterministic and prevent an AI session from
silently adding validation rules. Uppercase currencies, the expiry boundary, and positive
amounts should be explained during the take-home review.

P1 implementation: `PostPaymentRequest` is an immutable record with Jakarta constraints;
its `toString()` redacts the entire request. `FutureExpiryValidator` receives the application's
UTC `Clock` through constructor injection using Spring's constraint validator factory. Missing
or invalid-range months are left to field constraints; unsupported years produce a validation
failure. Expiry failures are class-level violations; the HTTP error mapper includes them
alongside field errors, using the logical field name `expiry`.

`JacksonConfiguration` rejects scalar coercion for integer, textual, and boolean types through
Boot's shared mapper customizer. P2 requires an actual JSON boolean for the bank's `authorized`
flag; strings and numbers cannot become an authorization decision. Missing/null request fields
remain null for Bean Validation to reject; the bank client rejects a missing/null decision.
This uses the existing Jackson support without custom deserializers. P3 applies `@Valid` at
the POST boundary with this mapper; model tests retain the detailed binding/validation checks.

## D4 - Safe payment storage

Keep the full card number and CVV only in the transient incoming request and outgoing bank
request. They must never enter the repository, API responses, logs, or exception messages.
Remove or redact the starter's request `toString()`, which currently includes CVV.

Persist one immutable payment value containing only the required response fields, keyed by
UUID in a `ConcurrentHashMap`. Sharing that safe representation for POST and GET is enough
for this small application; avoid maintaining duplicate response classes with identical fields.
Return the last four digits as an exactly four-character string.

P1 implementation: the shared stored/returned value is the `Payment` record; the duplicated
`PostPaymentResponse` and unused `GetPaymentResponse` classes were removed. The record's
constructor rejects a non-final status or a last-four value other than four ASCII digits,
preventing an accidental full PAN from entering the repository through that field. Constructor
error messages contain no supplied values; request validation owns the input metadata rules.

The repository's `ConcurrentHashMap` change was brought forward from P3 while migrating its
value type. That completes the storage model without leaving a mutable response or an unsafe
map for later orchestration to use. No persistence abstraction was added.

Reason: the assignment permits in-memory storage and requires masked retrieval. Keeping
less data makes both implementation and review simpler. In-memory records disappear on
restart and are local to one process; this solution does not claim production readiness.

## D5 - Bank wire format and outcome handling

The bank client sends `POST {bank.base-url}/payments` with these fields only:

```json
{
  "card_number": "2222405343240001",
  "expiry_date": "12/2030",
  "currency": "GBP",
  "amount": 100,
  "cvv": "012"
}
```

Format expiry as zero-padded `MM/YYYY`, using a stable locale. Default the configurable bank
base URL to `http://localhost:8080`; keep the gateway at its existing port 8090. Configure
connect and read timeouts, initially 2 seconds and 5 seconds respectively.

Require HTTP 200 and a valid JSON bank response with a boolean `authorized`. Map true to
`Authorized` and false to `Declined`. Require a nonblank `authorization_code` for an authorized result;
allow an empty, null, or absent code for a decline. Ignore additional bank response fields.
The bank code is not part of the gateway response or the stored payment. Do not reproduce
the card-ending simulator logic in code.

Store and return a payment only after a definitive, valid bank response. No technical failure
is converted into a decline. Do not automatically retry: a timeout can leave the actual bank
outcome unknown, and retrying a payment without idempotency could duplicate it. Durable
reconciliation and idempotency are outside this assessment's scope.

## D6 - Errors and rejection semantics

P4 implements this error contract. Invalid payment bodies return `Rejected`; validation
failures include safe field/global errors, while JSON-binding failures use the generic message.

| Situation | HTTP response | Bank call / stored payment |
| --- | --- | --- |
| Unsupported POST/GET response media type | 406 before validation or ID conversion | No bank call, repository lookup, or write |
| Invalid POST fields, malformed JSON, or wrong JSON types | 400, `status: Rejected`, safe message and optional field errors | No bank call; no record |
| Malformed retrieval UUID | 400, safe message | No bank call; no new record |
| Payment UUID not found | 404, safe message | No bank call; no new record |
| Bank HTTP 503 or connection failure | 503, safe availability message | At most one attempt; no record |
| Bank connect/read timeout | 504, safe timeout message | At most one attempt; no record |
| Bank HTTP 400, other non-success status, or invalid success body | 502, safe upstream message | One attempt; no record |

Example validation error:

```json
{
  "status": "Rejected",
  "message": "Payment request is invalid",
  "errors": [
    { "field": "card_number", "message": "must contain 14 to 19 digits" }
  ]
}
```

Malformed JSON may use the same status/message without field errors. Other error categories
need a safe `message`; they do not have a payment status or payment ID. Never echo rejected
values or raw bank response bodies, including through framework exception text.

Reason: a decline is a bank decision, rejection is input validation, and infrastructure failure
has no definitive payment result. The brief leaves HTTP error behavior unspecified. In
particular, a bank 400 after gateway validation indicates an integration problem, so return 502.

## D7 - Test the boundaries without Docker

Use the existing JUnit 5, Mockito, and Spring test support. Use `MockRestServiceServer` for
the bank client's real serialization and response handling; use MockMvc for HTTP behavior.
Exercise service orchestration and a POST -> GET application flow with the bank HTTP layer
stubbed. Use fixed clocks and independent in-memory test state.

Reason: most behavior is deterministic mapping, validation, and storage. These tests run
quickly without Docker; the supplied simulator remains a separate smoke-test target. Add
no coverage percentage target or extra testing framework solely for the assessment.

P1 uses a minimal Spring validation context with a fixed clock, a Jackson test slice importing
the production customizer, focused storage/clock-boundary tests, and the existing full-context
MockMvc retrieval tests. Retrieval checks both final statuses and exactly the seven allowed
response fields. No production POST route or bank test double was added for this phase.

Record exact verification outcomes in [progress](progress.md), including smoke checks that
could not be run. Keep [the acceptance matrix](implementation-plan.md#acceptance-matrix)
aligned with this contract.

## D8 - Local quality and security gates

The user requested automated security/cleanliness tooling after P1. Use Gradle's built-in
Checkstyle plugin plus the SpotBugs plugin with FindSecBugs. Wire the checks into the existing
`check`/`build` lifecycle for production and test code. Fail on findings, retain HTML/XML
reports, and keep tool versions pinned in `build.gradle`.

The initial pins are Checkstyle 12.3.1 (the Java 17-compatible line), SpotBugs Gradle plugin
6.5.15, SpotBugs engine 4.10.5, and FindSecBugs 1.14.0. Use maximum SpotBugs effort and include
low-confidence findings so potential issues are reviewed rather than silently discarded.

For Groovy configuration, use `Effort.MAX` and direct field access `Confidence.@LOW`.
The Kotlin-compiled `Confidence` enum generates a nested class named `LOW`; plain
`Confidence.LOW` resolves to that class in Groovy and cannot be assigned as an enum value.
Direct field access reads the actual constant and avoids IntelliJ's false `valueOf` warning.
Configure the two report tasks by their literal names (`spotbugsMain`/`spotbugsTest`) to
avoid the IDE's incorrect generic-type warning for `withType(SpotBugsTask)`.

Reason: a reviewer can run useful checks with the existing JDK/wrapper and no analysis server,
account, token, or source-code upload. A SonarQube deployment adds infrastructure to this small
assessment; the local tools cover the requested source hygiene and security-pattern analysis.
No dependency vulnerability database or coverage-percentage gate is introduced.

The Checkstyle rules cover common import, brace, whitespace, indentation, and line-length
mistakes. They preserve `.editorconfig`, including its final-newline policy, and leave the
simulator untouched. These checks report problems without automatically rewriting files.

Use Gradle's native Spring Boot BOM support, scoped to application dependencies, instead of
the starter's global `io.spring.dependency-management` plugin. The global management downgraded
the analysis tools' Commons Lang dependency and crashed SpotBugs (`SystemProperties` missing).
The native platform keeps Spring Boot 3.1.5 as the application baseline while allowing each
analysis tool to resolve its own dependencies. Avoid tool fixes that force newer libraries
onto the application runtime.

The original filters in `config/spotbugs/exclude.xml` cover two cases: `SPRING_ENDPOINT` is
[endpoint inventory](https://find-sec-bugs.github.io/bugs.htm#SPRING_ENDPOINT), and
`EI_EXPOSE_REP2` is excluded only for the service constructor accepting
`PaymentsRepository` and `AcquiringBankClient`; sharing configured beans is intentional Spring
dependency injection. P3 updates the exact constructor signature in the existing filter.
Other mutability/security warnings remain enabled. The starter's unnecessary retrieval debug
log was removed after a log-injection warning, and JSON tests now declare the specific Jackson
exception rather than a blanket `Exception`. This keeps the gate useful without adding
sanitization to a log line the application does not need.

The protocol regression added for D9 has one further test-only `UNENCRYPTED_SOCKET` filter,
restricted to the exact `TomcatRequestParsingTest` method and parameter types. It sends raw
HTTP solely to its own server bound to `127.0.0.1` on a random port, with no card data. Raw
HTTP is necessary to construct trailers that a normal HTTP client would refuse to send.
The unencrypted-socket detector remains enabled for production code and every other method.

P2 adds one constructor-specific `EI_EXPOSE_REP2` filter for the bank client's injected
`RestTemplate`. This is the application's deliberately shared, configured HTTP client; the
bank client neither exposes it nor mutates its settings. Keep all other representation
exposure checks enabled. The bank client is final to prevent subclass finalizers from
accessing a partially initialized object if URL construction fails. URI scheme checks use
an ASCII case-insensitive HTTP(S) pattern rather than Unicode case folding.

Sources: [Gradle Checkstyle integration](https://docs.gradle.org/8.2.1/userguide/checkstyle_plugin.html),
[SpotBugs Gradle integration](https://github.com/spotbugs/spotbugs-gradle-plugin),
[FindSecBugs](https://find-sec-bugs.github.io/),
[Checkstyle runtime compatibility](https://checkstyle.org/), and
[Spring Boot's native BOM support](https://docs.spring.io/spring-boot/docs/3.1.5/gradle-plugin/reference/htmlsingle/#managing-dependencies.gradle-bom-support).

## D9 - Fix the P1 review findings

F1: override the starter's embedded Tomcat 10.1.15 with application-scoped dependency
constraints for `tomcat-embed-core`, `tomcat-embed-el`, and `tomcat-embed-websocket`, all using
10.1.63. This release is published for all three modules and stays within the Java 17-compatible
Tomcat 10.1 family. Keep Spring Boot 3.1.5 and the Gradle wrapper unchanged; this is a targeted
server security update rather than an application framework migration.

Reason: the packaged 10.1.15 falls within the affected range of CVE-2023-46589. Native BOM
constraints let a patched server release win over the starter's older recommendation without
changing the analysis tools' dependencies. Keep the three embedded modules aligned when
changing this pin. Sources: [Apache's security advisory](https://tomcat.apache.org/security-10.html)
and [Tomcat version/Java compatibility](https://tomcat.apache.org/whichversion.html).

`TomcatRequestParsingTest` exercises the real embedded server with a test-only request reader.
It accepts a valid chunked body and requires HTTP 400 for invalid or oversized trailers even
when the reader handles the resulting `IOException`. This checks the container error-handling
path involved in the advisory. The test servlet is registered only by `@TestConfiguration`;
it does not add a production payment-processing route. No bank service or Docker is used.
This direct HTTP regression is not a full reverse-proxy penetration test or a complete
dependency CVE audit.

F2: enable `DeserializationFeature.FAIL_ON_TRAILING_TOKENS` in the existing shared Jackson
customizer. Field validation alone cannot inspect unread bytes. Tests reject a second object,
array, scalar, or invalid text after the payment object and preserve legal trailing whitespace.
The single-document rule will also apply to the bank response DTOs introduced in P2.

F3: correct the handoff's stale Git snapshot. At review time, P1 was already committed at
`c55bcf6`; the review fixes were subsequent working-tree changes. Those fixes are now committed
at `f4a1209` and included in the `dev` merge `1155874` used as the P2 baseline. Inspect Git again
before each session; the progress document is a snapshot and cannot track later user commits.

## D10 - P2 transport configuration and safe technical failures

`AcquiringBankClient` owns the bank interaction and package-private wire records. It accepts
a request that has already passed gateway validation and returns only a final `PaymentStatus`.
P3 owns validation at the POST boundary and payment creation. Expiry is
formatted with `Locale.ROOT`; PAN and CVV remain strings, and amounts remain integral `long`
values. Both wire records redact their string output. The P2 review adds a year limit of
9999 to request validation: a larger representable `YearMonth` would exceed `MM/YYYY` even
though it is in the future. Boundary tests cover 9999, 10000, and the maximum `YearMonth` year.

Bind `bank.base-url`, `bank.connect-timeout`, and `bank.read-timeout` through immutable
`BankClientProperties`. Defaults remain localhost:8080, 2 seconds, and 5 seconds; environment
overrides are `BANK_BASE_URL`, `BANK_CONNECT_TIMEOUT`, and `BANK_READ_TIMEOUT`. Append
`/payments` while retaining a configured base path. Fail startup for a non-HTTP(S) URL,
credentials, query, fragment, invalid port, or a timeout outside 1-2147483647 milliseconds.
Zero and sub-millisecond durations must not become the transport's unlimited timeout.

Use the existing Boot `RestTemplateBuilder` with `SimpleClientHttpRequestFactory` and output
streaming enabled. This keeps the configured mapper/customizers and selects a known transport
whose streamed POST cannot be automatically replayed for authentication or redirection.
The client makes one request and configures no retries. This is important because a timeout
does not prove the bank failed to charge the card. See the
[Spring 6.0.13 request-factory contract](https://docs.spring.io/spring-framework/docs/6.0.13/javadoc-api/org/springframework/http/client/SimpleClientHttpRequestFactory.html#setOutputStreaming(boolean)).

Translate failures to `BankClientException` with a safe fixed message and a `Reason`:

| Reason | Bank condition | Gateway HTTP status |
| --- | --- | --- |
| `UNAVAILABLE` | HTTP 503 or non-timeout connection/I/O failure | 503 |
| `TIMEOUT` | Connect/read timeout, including a wrapped timeout cause | 504 |
| `INVALID_RESPONSE` | Other HTTP statuses, malformed body/header, conversion failure, invalid decision or authorized code | 502 |

An upstream HTTP 504 belongs to `INVALID_RESPONSE`; `TIMEOUT` identifies a local transport
timeout, as distinguished in D6. A valid bank decline remains a normal result. Require HTTP
200 even when another status has an otherwise valid response body. Successful responses must
use a supported JSON content type and contain exactly one JSON document.

Do not attach upstream exceptions as causes or retain their bodies: their messages, causes,
and conversion diagnostics can contain PAN/CVV. Fixed reasons still support HTTP mapping and
operational classification without exposing raw payment data. No bank code or response body
is retained after the decision. There is no client logging or persistence.

Use `MockRestServiceServer` with the production configuration for contract, strict response,
error classification, single-attempt, and redaction tests. Separate configuration-binding
tests reject unsafe URLs and unlimited/overflowed timeouts. These tests need no Docker or
live bank. They verify the client boundary; P3 integration tests cover POST orchestration.
P4 integration tests verify the public error responses; P5 separately exercises the unchanged
simulator. See [progress](progress.md) for the actual smoke results.

## D11 - P2 response-reading failures

The P2 review reproduced two gaps in the bank client's exception boundary. Spring 6.0.13
can throw `NumberFormatException` while parsing a malformed or overflowing `Content-Length`,
including the raw header value in its message. It can also wrap a response-body read timeout
in a general `RestClientException` during JSON conversion, bypassing the transport-specific
handler.

Normalize numeric-header parsing failures to a sanitized `INVALID_RESPONSE`. Inspect timeout
causes in conversion failures before discarding the upstream exception, returning `TIMEOUT`
when appropriate. Preserve the existing HTTP-status precedence, including HTTP 503 as
`UNAVAILABLE` and upstream HTTP 504 as `INVALID_RESPONSE`. Catch the known parsing exception;
avoid a blanket `RuntimeException` handler that could hide programming defects.

Regression tests cover malformed, overflowing, and sensitive header values, and timeouts
after partial JSON or while checking the end of a complete JSON document. They use the
production mapper with deterministic response streams, assert exactly one attempt, and
require safe exception output without raw causes. No retries, dependencies, or analysis
exclusions are added. See [progress](progress.md) for the actual verification results.

## D12 - P3 payment creation and the validation boundary

`POST /payment` binds the existing request and applies `@Valid` before service orchestration.
The service calls the P2 bank client once. After a definitive authorization or decline, it
creates a gateway UUID, derives the last four digits, constructs one immutable `Payment`,
stores it once, and returns that same safe value. The processing method now returns `Payment`
instead of the starter's unused UUID-only result. A bank failure propagates before any write.
The public service method expects an already validated request, as does the bank client.

Both outcomes return HTTP 201 and a relative `Location: /payment/{id}`. Building the location
from the generated UUID avoids dependence on incoming host or forwarding headers. GET reads
only the repository and returns the same seven fields. The bank client returns only a status,
so authorization codes never reach gateway storage or responses. Separate payment attempts
receive separate IDs; idempotency remains outside the assessment scope.

Bring a minimal part of P4 forward: handle validation and JSON-binding exceptions with a
fixed, generic HTTP 400 message, without logging or retaining the exception. Framework
diagnostics can contain rejected field values or raw JSON. Exposing POST in P3 must preserve
the existing rule against logging PAN/CVV. P4 completes the explicit `Rejected` body, safe
field/global errors, bad-UUID handling, and technical-error HTTP mapping.

Use full-context MockMvc tests with the real controller, service, bank client, mapper,
validator, and repository, stubbing only bank HTTP through `MockRestServiceServer`. A fixed
UTC clock makes expiry checks deterministic. For both outcomes, verify the exact bank body,
201/location/UUID, safe stored metadata, and matching GET JSON; reset the bank expectations
before GET so any additional bank request fails. Verify repository writes through a spy,
without adding test-only repository APIs. Each test reads only its own generated IDs.

Focused service tests verify bank-before-store ordering, one write, distinct IDs, and no
repository interaction or retry for any typed bank failure. HTTP rejection samples cover
field and combined-expiry validation, numeric PAN coercion, malformed JSON, and extra JSON
documents, with no bank call/write or sensitive response/request-time log output. P4 expands
these samples into the complete error-contract matrix. No dependency or persistence layer
is added, and the existing constructor-specific injection filter keeps its narrow scope.

## D13 - P3 response negotiation and framework logging guards

The P3 review showed that an unsupported `Accept` header could fail response conversion
after authorization and storage, returning HTTP 406 without a gateway ID. Declare
`application/json` as the POST mapping's producible media type so incompatible response
formats are rejected during handler selection, before validation, bank calls, or writes.
Missing `Accept`, JSON, and wildcard requests keep the existing creation/retrieval contract.
This prevents a known local response incompatibility from becoming a payment attempt;
idempotency and recovery from lost network responses remain outside this assessment.

Safe exception advice alone does not prevent Spring's own debug diagnostics from including
rejected values. Keep `org.springframework.web.method.HandlerMethod` and
`org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver`
at INFO even when parent/root logging is DEBUG or TRACE. Warnings, errors, and other
framework/application diagnostics remain available. Retain these class-level guards when
changing logging settings; enabling verbose logging on these two categories can expose
validation or JSON-binding data.

Regression tests reject XML, plain-text, and PDF response requests with no bank call or save,
and exercise both final outcomes with missing, JSON, and wildcard `Accept`. Logging tests
exercise validation and numeric-PAN binding failures with parent web logging at DEBUG and
TRACE. They inspect formatted log events and exception diagnostics for synthetic sensitive
values, assert that other verbose diagnostics remain active, and restore logger state in
`finally`. No new dependency or analysis exclusion is needed. See [progress](progress.md)
for the before/after verification results.

## D14 - P4 rejection details and technical HTTP failures

Use a separate immutable `RejectedPaymentResponse` containing `status: Rejected`, the fixed
message `Payment request is invalid`, and an optional `errors` list. Each `ValidationError`
contains only a field name and a controlled constraint message. Map Java names to the public
snake_case input names; report the combined month/year violation under the logical field
`expiry`. Sort and deduplicate details for deterministic output, and copy the list so the
response owns immutable metadata. Do not copy rejected values, binding results, exception
messages, or constraint attributes into the response. The current constraint messages are
application-controlled constants.

Malformed documents, wrong JSON types, scalar coercion, and overflow return the same rejected
status/message without field details. This keeps parser diagnostics and raw JSON private.
Rejection happens before controller/service processing, so it has no ID, bank call, or save.

Map the final, sanitized `BankClientException` reasons to 503/504/502 as specified in D6.
Only this exception's fixed message is reused; it retains no upstream body or cause. Technical
errors use the existing message-only `ErrorResponse` and have no payment status or ID.
The service already propagates these failures before saving, and no retry is introduced.

Keep the existing Spring/JDK UUID conversion. Unparseable IDs return a fixed safe HTTP 400
message. Spring 6.0.13 also treats whitespace-only input as a missing variable after conversion;
map that client-input case explicitly to 400 rather than 500. A genuinely missing binding
remains an internal error with a generic message. Preserve the existing unknown-ID 404 body,
`Page not found`. Expected client/not-found outcomes no longer produce application stack-trace
logs, and the P3 response-negotiation and framework-logging guards remain in force.

Use full-context tests with a shared fixed UTC clock, a real bank client and repository,
mocked bank HTTP, and a repository spy. Cover required/null/blank fields, validation boundaries,
global expiry errors, binding/overflow/document failures, long amounts and year rollover,
bank HTTP/transport/body/header failures, response-read timeouts, and lookup errors. Rejected
requests have no bank expectation; technical failures expect one attempt. Both prohibit writes.
The existing success, verbose-log, and masking regressions remain active. No production
test-only repository API, dependency, or analysis exclusion is added.

## D15 - P4 lookup negotiation and request logging

The P4 review reproduced two malformed-ID logging paths. With an incompatible `Accept`,
the JSON exception response could not be written. Spring fell back to the original UUID
conversion exception and logged the raw ID at WARN. Independently, the production
`DispatcherServlet` logged the raw URI when parent web logging was DEBUG or TRACE. A client
mistakenly sending a PAN as the ID would therefore put it in logs despite the safe advice.

Declare JSON on GET as well as POST. Reject incompatible formats during handler selection,
before UUID conversion or repository access. This deliberately gives media negotiation
precedence: an unsupported GET format returns 406 even when the ID is malformed or missing
from storage. Missing `Accept`, JSON, and wildcard requests retain 200/400/404 lookup behavior.
The error mapper and existing UUID conversion remain unchanged.

Keep `org.springframework.web.servlet.DispatcherServlet` at INFO alongside the two D13 MVC
guards. Real-server root TRACE verification also exposed raw request data in
`org.apache.coyote.http11.Http11InputBuffer` and
`org.apache.catalina.authenticator.AuthenticatorBase`; keep these exact categories at INFO.
Retain warnings/errors and other verbose diagnostics. Explicitly overriding these leaf
levels can expose sensitive request data and is outside the guarded logging configuration.

Add embedded-Tomcat HTTP tests rather than relying only on MockMvc: its test dispatcher uses
a different logger category. Cover malformed/blank/unknown IDs and both stored final outcomes
with incompatible, missing, JSON, and wildcard `Accept`. Verify no bank calls or writes and
no repository access for rejected formats. Capture formatted log events and exception text
under parent web and root DEBUG/TRACE, require other verbose web events to remain active,
and restore logger state in `finally`. Log capture is synchronized with the server threads.
The test caller's JDK HTTP-client wire logger is held at INFO in test configuration only;
gateway/server diagnostics are captured without filtering. No dependency or analysis
exclusion is added. See [progress](progress.md) for before/after results.

## D16 - P5 runnable examples and final verification

Keep startup, API examples, configuration, and assessment limits in README rather than
introducing a demo application or extra test dependencies. Label PowerShell and Bash syntax
separately. Set both `JAVA_HOME` and executable `PATH`: the wrapper uses the former while
direct `java -jar` uses the latter. Generate January of the next UTC year, use synthetic cards,
and follow the returned relative `Location` for both final outcomes. PowerShell pipes JSON
to curl for expected HTTP errors, avoiding native-argument quoting problems; Bash prints
response separators and extracts `Location` with the existing shell tools.

The final runtime review found that generated OpenAPI advertised POST success as 200 even
though the controller returns 201. Declare the 201 response with the existing Swagger
`ApiResponse` annotation. This documents the established behavior without changing HTTP
processing or adding a dependency. README includes the rejection and technical-error bodies
and explicitly leaves the 406 body unspecified.

Keep normal automated tests independent of Docker. Final verification uses `clean build`
and a separate executable-JAR smoke run against the supplied, unchanged Docker simulator.
Compare its request counter before and after each outcome: a valid attempt calls the bank
once; retrieval, validation failures, and incompatible response formats do not call it.
Check safe POST/GET equality, technical errors, OpenAPI/Swagger availability, and gateway
logs, then stop only the demonstration resources created for the session. Record commands,
actual results, environment overrides, and any unverified areas in [progress](progress.md).

The demonstration does not expand the production scope. Process-local, non-durable storage,
independent repeated attempts, and ambiguous bank outcomes remain deliberate assessment
limits; no retries, idempotency, reconciliation, authentication, or deployment stack is added.

## D17 - P5 JDK bank transport logging guard

The final review reproduced a diagnostic path outside the existing Spring/Tomcat guards.
The real `SimpleClientHttpRequestFactory` uses JDK `HttpURLConnection`, which logs response
headers at FINE (bridged to DEBUG). A malformed bank header containing PAN/CVV therefore
reached logs under root DEBUG/TRACE before the client produced its safe `INVALID_RESPONSE`.
Default INFO logging and the sanitized API response remained safe.

Hold the exact `sun.net.www.protocol.http.HttpURLConnection` category at INFO, retaining
warnings/errors and other verbose diagnostics. This prevents the transport header dump;
sanitizing the later exception cannot remove an earlier log event. Keep the existing transport,
finite timeouts, single-attempt behavior, and error mapping. No dependency or analysis
exclusion is needed. Retain the guard when changing logging settings.

Add a full-context API regression with a real JDK loopback bank server and the production
HTTP client. `MockRestServiceServer` bypasses the JDK transport and cannot detect this leak.
At root INFO, DEBUG, and TRACE, require a safe 502, exactly one bank request, no repository
interaction, and no synthetic PAN/CVV or raw header content in log events/exception text.
Require other verbose Spring diagnostics to remain active. Use a fixed clock, synchronize
log snapshots with the server thread, restore logger state in `finally`, and stop the bank
after the class. Normal tests still require no Docker or external bank. See
[progress](progress.md) for the before/after results.