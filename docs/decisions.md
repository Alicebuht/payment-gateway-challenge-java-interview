# Design decisions and assumptions

The gateway implements the take-home assessment on Java 17. These are the final design
choices, contracts, and limits; implementation history belongs in Git. See
[progress](progress.md) for the current branch, verification evidence, and submission state.

## D1 - Extend the existing application

Use Spring Boot 3.1.5, the Gradle 8.2.1 wrapper, Spring MVC, Jakarta validation, Jackson,
constructor injection, and a dedicated acquiring-bank client. Keep the existing dependencies
unless a concrete requirement needs another. A controller, service, bank adapter, and
thread-safe in-memory repository are sufficient; no repository interface hierarchy,
reactive stack, resilience framework, database, or deployment stack is needed.

## D2 - Gateway HTTP and JSON contract

Expose `POST /payment` and `GET /payment/{id}` without an `/api` prefix. Input uses snake_case;
responses retain camelCase. Both mappings produce JSON. Missing `Accept`, JSON, and wildcard
requests work; incompatible formats receive 406 before validation, UUID conversion,
repository access, or bank calls. A 406 body has no promised JSON schema.

Example input (expiry is illustrative and must be future when executed):

```json
{
  "card_number": "0000000000000001",
  "expiry_month": 1,
  "expiry_year": 2030,
  "currency": "GBP",
  "amount": 100,
  "cvv": "012"
}
```

Authorized and declined attempts create records and return 201 with relative
`Location: /payment/{id}`. GET returns 200 with the identical seven safe fields:

```json
{
  "id": "f92d6b7b-30e6-40b6-b0a2-65c446d1aac2",
  "status": "Authorized",
  "cardNumberLastFour": "0001",
  "expiryMonth": 1,
  "expiryYear": 2030,
  "currency": "GBP",
  "amount": 100
}
```

Allocate a gateway UUID before the bank call. It becomes a payment ID only after a definite
valid decision; otherwise it is a diagnostic `attemptId`, with no stored payment. It is
independent of the bank authorization code. See [D18](#d18---unknown-outcomes-and-attempt-diagnostics).

## D3 - Validation boundaries

- All six input fields are required. Nullable record components allow omission/null to be
  rejected rather than silently becoming zero.
- PAN and CVV must be JSON strings of 14-19 and 3-4 ASCII digits. Preserve leading zeroes;
  do not trim, remove separators, apply Luhn, or add brand restrictions absent from the brief.
- Expiry month/year and amount require integer JSON tokens. Reject numeric strings,
  fractions, booleans, overflow, and non-scalar values. Text/boolean coercion is also disabled.
- Accept exactly uppercase `GBP`, `USD`, and `EUR`, the chosen three ISO currencies.
- Compare combined expiry with an injected UTC `Clock`: it must be strictly after the current
  `YearMonth`. The current month is rejected. This literal reading is a documented assessment
  assumption; it differs from treating cards as valid through the end of their expiry month.
- Cap expiry year at 9999 for the bank's four-digit year. Reject invalid/unrepresentable dates.
- Amount is a strictly positive `long` in minor units, from 1 through `Long.MAX_VALUE`.
  Positivity and the upper bound are assumptions because the brief specifies only an integer.

`PostPaymentRequest` is immutable and redacts its entire string output. Field constraints
handle individual rules; the clock-injected `FutureExpiryValidator` handles combined expiry.
No floating-point conversion, currency conversion, or rounding is involved.

## D4 - Safe payment storage

Retain full PAN/CVV only in transient gateway/bank inputs. Never place them in stored payment
values, responses, logs, exception text, or DTO string output. Persist an immutable `Payment`
with only the seven response fields, keyed by UUID in `ConcurrentHashMap`.

The payment constructor accepts only Authorized/Declined and exactly four ASCII last digits.
The shared API status enum also contains Rejected for rejection responses; the constructor
prevents it from entering stored records. Splitting equivalent response/storage models or
adding another status enum would not improve the present flow.

In-memory records disappear on restart and are local to one process. This deliberately
satisfies the assessment storage requirement without claiming durable or distributed storage.

## D5 - Bank wire format and outcome handling

Send `POST {bank.base-url}/payments` with exactly `card_number`, `expiry_date` (`MM/YYYY`),
`currency`, integer `amount`, and string `cvv`. Format expiry with `Locale.ROOT`. Preserve any
configured base path. Bank DTOs are separate package-private records and redact string output.

Trust HTTP 200 only, with an actual boolean `authorized`. True requires a nonblank
`authorization_code`; false permits an absent/null/empty code. Ignore additional bank fields.
The adapter returns only Authorized/Declined; bank codes remain transient and are not stored
or returned. Do not duplicate the simulator's card-ending rules in gateway code.

A technical failure has no definitive payment result. Do not convert it to Declined, save a
payment, or automatically retry. The bank may have processed a request even when its response
is lost or malformed. See [D18](#d18---unknown-outcomes-and-attempt-diagnostics).

## D6 - Errors and rejection semantics

| Situation | HTTP response | Bank/repository effect |
| --- | --- | --- |
| Incompatible POST/GET response format | 406 before binding/conversion | No bank call, lookup, or write |
| Invalid POST fields/document/types | 400 Rejected, fixed message, optional safe errors | No bank call or record; no attempt reference |
| Malformed retrieval UUID | 400, fixed message | No bank call or new record |
| Unknown UUID | 404, legacy `Page not found` message | Repository lookup only |
| Local payment-processing capacity exhausted | 503, known unprocessed outcome, retryable | No bank call or record |
| Recognized connection, DNS or TLS setup failure | 503, known unprocessed outcome, retryable | No payment sent or stored |
| Bank HTTP 503 | 503, unknown outcome, no retry | One bank call, no record |
| Local connect/read timeout | 504, safe failure metadata | One attempt at most; no record |
| Other status, malformed/missing response, or unclassified I/O failure | 502, safe failure metadata | One attempt; no record |

A validation response contains `status: Rejected`, `message: Payment request is invalid`,
and optional `errors` containing controlled field/message pairs. JSON syntax/type failures
omit `errors`; parser diagnostics and rejected values are private. Rejected requests have no ID.

Lookup errors contain `message` only. Attempt failures carry a diagnostic UUID and two flags.
A local timeout produces the following response.

```json
{
  "attemptId": "8c065e58-846f-4ea6-9aa4-a420f50dce1f",
  "message": "Acquiring bank request timed out",
  "outcomeUnknown": true,
  "retryable": false
}
```

Upstream HTTP 504 maps to 502. Gateway 504 identifies a local timeout. See
[D18](#d18---unknown-outcomes-and-attempt-diagnostics) for the retry decision.

## D7 - Test the boundaries without Docker

Use JUnit 5, Mockito, fixed clocks, and existing Spring test support. `MockRestServiceServer`
covers exact bank serialization, decisions, parsing, and technical classifications. Full-context
MockMvc tests exercise validation, orchestration, HTTP errors, safe storage, and POST/GET equality.
Repository spies observe writes without adding production test-only APIs.

Declare repository spies at test-class scope and inject dependencies through constructors.
Final fields make initialization explicit, including to IDE inspections that do not recognize
`@SpyBean` field injection. Shared log capture takes immutable snapshots under the same monitor
as Logback's append method, keeping asynchronous server diagnostics safe to inspect.

Owned loopback servers cover behavior hidden by mocks: the actual bank transport, dropped
responses after full request receipt, configured read timeouts, sensitive diagnostics, and
embedded-server request parsing. Tests need no Docker or external bank and avoid arbitrary
sleeps. Latches coordinate timeout fixtures; cleanup stops servers and restores logger state.
No test framework or coverage-percentage gate is added solely for the assessment.

## D8 - Local quality and security gates

Gradle `check`/`build` run Checkstyle 12.3.1 and SpotBugs 4.10.5 with FindSecBugs 1.14.0 for
production/test code. SpotBugs plugin 6.5.15 uses maximum effort, low-confidence findings, and
failing gates. Reports are retained. These checks need no analysis server, token, or upload
and do not constitute a complete dependency CVE audit.

Use native, application-scoped Spring Boot BOM support so application versions do not
incorrectly constrain analysis-tool dependencies. Groovy uses `Effort.MAX`, `Confidence.@LOW`,
and literal SpotBugs task names for compatible enum resolution and IDE configuration.

Keep `.editorconfig` and `imposters/` unchanged. The filters are limited to:

- `SPRING_ENDPOINT`, informational endpoint inventory rather than a vulnerability finding.
- Constructor-specific `EI_EXPOSE_REP2` for `PaymentGatewayService(PaymentsRepository,
  AcquiringBankClient, GatewayCapacityProperties)` and `AcquiringBankClient(RestTemplate, BankClientProperties)`.
  Shared configured dependencies are intentional; copying them would break the flow.
- `UNENCRYPTED_SOCKET` for the exact loopback-only method
  `TomcatRequestParsingTest.validatesTrailersEvenWhenTheApplicationHandlesTheReadFailure`.
  Raw HTTP is required to send malformed trailers; the detector remains enabled elsewhere.

Do not disable gates or introduce broad suppression filters. The protocol and logging tests
remain because they verify concrete security boundaries; reducing documentation history does
not justify deleting those protections.

Spring invokes `@ExceptionHandler` methods reflectively. Configure that annotation as an IDE
inspection entry point if it is reported unused; do not add direct calls, dependencies, or
source suppressions solely to satisfy the IDE. HTTP integration tests verify the advice wiring.

## D9 - Embedded server and JSON document hardening

Constrain embedded Tomcat core/EL/WebSocket together to 10.1.63, within the Java 17-compatible
10.1 line, rather than broadly migrating Spring Boot. This addresses the starter's exposure
to CVE-2023-46589. A test-only servlet and raw loopback HTTP regression cover valid/invalid
chunked trailers even when the application handles the read failure. No production route is
added. See [Apache's advisory](https://tomcat.apache.org/security-10.html) and
[Java compatibility](https://tomcat.apache.org/whichversion.html).

The shared Jackson mapper enables `FAIL_ON_TRAILING_TOKENS`: both incoming payments and bank
responses must contain one JSON document. Legal trailing whitespace is accepted. Additional
objects, arrays, scalars, and garbage are rejected.

## D10 - Bank transport configuration and safe technical failures

Use the named, qualified `bankRestTemplate` through the existing Boot builder and shared
Jackson customization. Explicit qualification preserves the bank's configuration when other
HTTP clients are added. Select `SimpleClientHttpRequestFactory` with output streaming enabled;
a streamed POST cannot be replayed automatically for authentication or redirection.
See [the Spring transport contract](https://docs.spring.io/spring-framework/docs/6.0.13/javadoc-api/org/springframework/http/client/SimpleClientHttpRequestFactory.html#setOutputStreaming(boolean)).

Defaults are localhost:8080, a 2-second connect timeout, and a 5-second read timeout. Immutable
`BankClientProperties` rejects unsafe/non-HTTP(S) URLs, credentials, query, fragment, invalid
ports, and timeouts outside 1-2147483647 milliseconds. Zero/sub-millisecond values cannot
become unlimited timeouts. Environment overrides are documented in README.

## D11 - Bank I/O and response-reading failures

`BankClientException` retains only a fixed message and Reason. Never retain upstream bodies
or causes, whose parser/header diagnostics may contain sensitive input.

Timeout causes take precedence and map to TIMEOUT. The configured JDK transport connects
before writing the payment. For transport access errors we treat `ConnectException`,
`UnknownHostException` and `SSLHandshakeException` as connection setup failures
(`CONNECT_FAILED`). Recheck this assumption if the transport or replay policy changes.
Other I/O failures, including EOF and connection reset, map to INVALID_RESPONSE.

Malformed numeric headers can throw `NumberFormatException`; media types can fail before JSON
conversion. Normalize these known errors rather than catching arbitrary programming defects.
Inspect timeout causes in conversion exceptions, since a body-read timeout can be wrapped in
a general `RestClientException`. HTTP-status precedence remains: upstream 503 is UNAVAILABLE;
other unexpected statuses are INVALID_RESPONSE. No automatic retry is introduced.

## D12 - Payment creation and the validation boundary

Apply `@Valid` before service orchestration. The service allocates an attempt UUID and checks
capacity. Admitted requests call the bank once and store a payment only after a definite
valid decision. On success, the attempt UUID becomes the stored payment ID. Derive only the
last four digits; do not retain the request or bank code. Return that same value for POST/GET.

On a typed bank failure, retain only the attempt UUID, safe reason/message, and one warning.
`PaymentAttemptException` carries that safe context to HTTP advice without an upstream cause.
No record is saved. The service and adapter accept already validated input; duplicating
validation inside them would add another source of rules.

## D13 - Response negotiation and framework logging guards

Declare JSON on both routes during handler selection. Reject unsupported formats before a
payment attempt, rather than discovering response-conversion failure after a bank call/write.
Missing, JSON, and wildcard Accept preserve supported creation/lookup behavior.

Hold `org.springframework.web.method.HandlerMethod` and
`org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver`
at INFO: their verbose argument/exception diagnostics can contain rejected input. Warnings,
errors, and other verbose diagnostics remain available. Retain the guards when changing
logging configuration; intentionally overriding protected leaf levels can expose card data.

## D14 - Rejection details and technical HTTP failures

Use immutable `RejectedPaymentResponse`/`ValidationError` metadata. Map public snake_case field
names and logical `expiry`; deduplicate and sort details. Constraint messages are controlled
constants. Never copy rejected values, binding results, exception text, or constraint attributes.
Copy the errors list defensively and omit it for malformed documents/types.

Use a separate immutable `PaymentFailureResponse` for bank errors and a message-only
`ErrorResponse` for lookup errors. Financial uncertainty belongs in explicit failure metadata,
not an Authorized/Declined/Rejected stored status or an invented pending payment record.

## D15 - Lookup negotiation and request logging

Keep normal Spring/JDK UUID conversion. Unparseable IDs and whitespace missing after conversion
receive safe 400 messages; genuine missing bindings retain a generic 500. Unknown payments
use `PaymentNotFoundException` while preserving the legacy external 404 message.

Protect raw URI/request diagnostics by holding the production DispatcherServlet and Tomcat's
`Http11InputBuffer` and `AuthenticatorBase` categories at INFO. Real-server tests are required
because MockMvc's test dispatcher uses a different logger category. Capture formatted events
and throwable text, require other verbose diagnostics, and restore settings after each test.

## D16 - Runnable examples and final verification

Keep startup, API examples, configuration, and assessment limits in README. Label shell syntax
and set both JAVA_HOME and PATH: the wrapper uses the former while direct `java -jar` uses
the latter. Generate January of the next UTC year at execution time and use synthetic cards.
Follow relative Location headers for both final outcomes. Declare actual POST 201 and failure
schemas in OpenAPI; generated documentation must match the HTTP contract.

Before submission run `clean build`, including quality gates, then the unchanged simulator
smoke when available. Compare bank request counters, safe POST/GET equality, error metadata,
OpenAPI/Swagger, and diagnostics. Stop only owned demonstration resources. Record actual
commands/outcomes in progress; do not push/open a PR against `cko-recruitment`.

## D17 - JDK bank transport logging guard

Hold `sun.net.www.protocol.http.HttpURLConnection` at INFO. Its response-header dump occurs
before adapter exception sanitization and can expose a malformed header's PAN/CVV under root
DEBUG/TRACE. A real bank-transport regression is necessary because MockRestServiceServer
bypasses this layer. Keep warnings/errors and other verbose Spring diagnostics active.

The named logger guards depend on the chosen runtime. Exercise the actual production client
and embedded server in regression tests so framework/JDK upgrades expose changed diagnostics,
instead of relying solely on remembered internal class names.

## D18 - Unknown outcomes and attempt diagnostics

A 503 can come from the gateway or the bank. Use the cause to set retry guidance.

- For local capacity rejection or `CONNECT_FAILED`, the gateway did not send the payment.
  Return `outcomeUnknown: false`, `retryable: true` and `Retry-After: 1`. The one-second
  minimum discourages immediate resubmission. Recovery may take longer. A later POST
  is a new attempt.
- An upstream 503, missing or invalid response, or timeout leaves the outcome unconfirmed.
  Return `outcomeUnknown: true` and `retryable: false`. The same timeout exception can occur
  during connection or response reading, so the gateway does not guess from error text.
  Omit `Retry-After` even if the bank supplied it, since resubmission could duplicate a charge.

The gateway never retries a POST automatically. See [RFC 9110 section 9.2.2](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.2.2).
Each bank failure produces one WARN with the local `attemptId`, reason and elapsed milliseconds.
Exclude request fields, upstream headers, bodies and exception objects. A failed attempt has
no payment record. GET returns 404 even when the bank may have processed it.

For an unknown outcome, retain the reference and investigate with the bank before resubmitting.
The simulator has no reconciliation API and never receives the gateway UUID. In production,
persist a pending attempt before sending, associate it with a merchant-scoped idempotency
key and pass a supported reference to the bank. Keep uncertain attempts open, reconcile
them against bank status or settlement data, and expose the resolved outcome to the merchant.
This would require durable shared storage, merchant authentication, HTTPS and a retention
policy. The assessment stores only confirmed decisions.

## D19 - Bank concurrency and measured local capacity

Use `Semaphore.tryAcquire()` with a positive `gateway.max-concurrent-payments` limit
(default 32 per instance). A permit covers the bank call and final map write. Release it in
`finally`. Validate and negotiate the response before admission. GET bypasses the semaphore.

Reject excess POSTs immediately. A short wait could absorb brief bursts, but every waiter
would occupy a servlet thread while the bank is slow. Immediate rejection favors responsive
lookups at the cost of more busy responses. Tune the limit to measured bank capacity.
The gateway returns 503 with `Gateway payment processing is busy` and the flags in D18.
Log the first rejected UUID at INFO and sample at most one every ten seconds per instance.
The sample indicates saturation without flooding logs. It cannot count all rejections or
trace every busy ID.

Keep the original `ConcurrentHashMap` and retain all completed payments until process exit.
Storage limits or eviction would introduce extra retention and admission semantics beyond
this take-home. The map can grow, data is not durable, and multiple instances do not share
records. The concurrency guard does not change those documented limits.

Use the existing JDK HTTP client/server and JUnit for an opt-in Gradle `loadTest`. Its real
embedded gateway and bank stub bind to loopback on random ports. Warm up 50 transactions,
then run healthy traffic (300 transactions, 4 clients), slow-bank overload (400, 32 clients,
100 ms simulated bank work), and recovery (100, 4 clients), with the payment limit set to 8.
Each transaction POSTs then GETs either its created payment or a known seed payment. Ten
percent of POSTs are invalid; valid traffic includes both authorization and decline.

Assert one bank request per created payment, no calls for invalid/busy requests, a peak no
higher than 8, successful lookup for every transaction, and no overload after recovery.
Report status counts, bank calls/peak, throughput, and nearest-rank p50/p95/p99 POST/GET
latency. Measurements exclude warmup and have no machine-dependent latency pass threshold.
This is a finite closed-loop local experiment: gateway, stub, and generator share one JVM,
so results include generator/JIT/host contention and are not production capacity or an SLA.
The tagged test is excluded from normal `check`; its source still passes normal quality gates.