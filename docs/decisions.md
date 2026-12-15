# Design decisions and assumptions

## D1 - Extend the existing application

Spring MVC validates and routes requests. A service coordinates the bank call and storage.
The bank client owns the simulator protocol. GET reads the repository directly. The starter's
Java 17 and Spring Boot stack supports this flow without a database or messaging system.

## D2 - Gateway HTTP and JSON contract

Requests use snake_case. Responses retain the starter's camelCase names. This synthetic
`POST /payment` example uses a future expiry. Adjust the year as needed.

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

Both decisions create a payment, so both return 201 with `Location: /payment/{id}`.
Following that relative URI returns 200 with the same seven fields. For example, an
authorization returns the following body.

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

## D3 - Validation boundaries

- Card numbers and CVVs are digit strings so leading zeroes survive. The brief specifies
  length and digits only. A Luhn or brand check would reject some simulator inputs.
- The combined expiry must be strictly after the current UTC month. The brief says
  “in the future”, so the current month fails. A fixed `Clock` makes rollover tests
  deterministic. The four-digit bank format caps the year at 9999.
- The supported ISO currencies are `GBP`, `USD` and `EUR`. The brief allows at most three.
- We assume a purchase amount must be positive. A `long` stores minor units exactly
  without rounding. Jackson rejects fractions, numeric strings and overflow for integers.

## D4 - Safe payment storage

Only the outgoing bank request needs the full card number and CVV after validation.
Request and bank models redact their string output. The immutable `Payment` constructor
accepts only a final status and exactly four card digits. The same value serves POST
and GET. A `ConcurrentHashMap` retains records until restart, with no eviction or sharing
between instances. That meets the assessment's in-memory storage allowance.

## D5 - Bank wire format and outcome handling

The adapter sends `card_number`, `expiry_date` (`MM/YYYY`), `currency`, `amount` and
`cvv` to the bank's `/payments` route. Only the simulator applies card-ending rules.
Accept HTTP 200 with a boolean `authorized`. True requires a nonblank `authorization_code`.
False allows an empty or absent code. Discard the code after validation.

## D6 - Errors and rejection semantics

A decline is a bank decision that a merchant can retrieve. Rejection means validation
prevented a bank call. A technical failure creates no record because the gateway lacks
a confirmed decision. See the [API contract](../README.md#api-contract) for responses.

## D7 - Test the boundaries without Docker

Fixed-clock tests cover expiry boundaries. MockMvc and a stub bank verify the exact
wire format, call counts, storage and retrieval. Local HTTP servers exercise dropped
responses, timeouts and logging paths that mocks bypass. Only the demo needs Docker.

## D8 - Local quality and security gates

Gradle runs Checkstyle and SpotBugs with FindSecBugs on production and test code.
The [exclusions](../config/spotbugs/exclude.xml) cover endpoint inventory (`SPRING_ENDPOINT`),
two constructors that intentionally share Spring dependencies (`EI_EXPOSE_REP2`), and the
loopback socket used to send malformed HTTP trailers (`UNENCRYPTED_SOCKET`).

## D9 - Embedded server and JSON document hardening

Keep embedded Tomcat core, EL and WebSocket aligned at 10.1.63. The regression test
for [CVE-2023-46589](https://tomcat.apache.org/security-10.html) checks malformed
chunked trailers even when the application handles the read failure.
Jackson rejects trailing documents and scalar coercion so both sides parse one typed
JSON message.

## D10 - Bank transport configuration and safe technical failures

The qualified `RestTemplate` uses the JDK transport with
[output streaming](https://docs.spring.io/spring-framework/docs/6.0.13/javadoc-api/org/springframework/http/client/SimpleClientHttpRequestFactory.html#setOutputStreaming(boolean))
to avoid replaying POSTs on authentication challenges or redirects. The client preserves
configured base paths. Reject URLs containing credentials, queries or fragments and
require finite timeouts between 1 and 2147483647 ms. See [configuration](../README.md#configuration).

## D11 - Bank I/O and response-reading failures

Recognized connection, DNS and initial TLS handshake failures precede the request body
on this transport. Revisit that assumption if the client changes. Timeouts take precedence
even when wrapped by a converter. A local timeout maps to 504, a bank 503 to 503 and
other unexpected statuses (including bank 504), malformed or lost responses to 502.

## D12 - Payment creation and the validation boundary

`@Valid` runs before admission. The gateway allocates a UUID for each valid attempt.
It becomes the payment ID only after one bank call produces a confirmed decision.
Failed attempts use that UUID for diagnostics only.

## D13 - Response negotiation and framework logging guards

Both endpoints declare JSON before Spring selects a handler. An incompatible `Accept`
returns 406 before a payment could be processed. Spring argument and exception loggers
stay at INFO because verbose diagnostics can include rejected input.

## D14 - Rejection details and technical HTTP failures

Validation errors contain public field names and fixed messages. Malformed JSON and
type errors omit field details to avoid quoting input. Technical failures instead expose
an attempt ID and retry flags. Bank bodies and parser exceptions never enter those responses.

## D15 - Lookup negotiation and request logging

An unparseable or blank ID returns 400. A missing payment preserves the starter's 404
message. Spring and Tomcat request loggers stay at INFO because invalid paths can contain
sensitive input. Embedded-server tests exercise the production logging categories.

## D16 - Runnable examples and final verification

The Java enum spans all three business outcomes. OpenAPI limits each response to the
values it can actually return. Stored payments permit `Authorized` or `Declined`, while
invalid POSTs return `Rejected`. Tests query `/v3/api-docs` for status sets, response
schemas, lookup errors, amount minimum and the creation header. The [demo](../README.md#demo)
uses next January for expiry and follows the returned URI for either bank decision.

## D17 - JDK bank transport logging guard

The JDK HTTP logger can print raw response headers before the adapter sanitizes a bank
failure. Keep that category at INFO and exercise it with the real transport. The
[logger settings](../src/main/resources/application.properties) depend on the runtime,
so rerun those tests after upgrades.

## D18 - Unknown outcomes and attempt diagnostics

- Capacity rejection and recognized setup failures mean the request was never sent.
  Return `outcomeUnknown: false`, `retryable: true` and `Retry-After: 1`. The delay
  discourages immediate resubmission. Recovery can take longer.
- A bank 503, lost or invalid response, or timeout leaves the outcome uncertain.
  Return `outcomeUnknown: true` and `retryable: false`. Omit even a bank-supplied retry
  header. A timeout alone cannot distinguish connecting from reading a response.

Each valid POST starts a new attempt, so the gateway [never retries automatically](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.2.2).
A bank failure produces one warning with the attempt UUID, reason and elapsed time.
A failed lookup cannot rule out a charge. The simulator has no reconciliation API.
A production system would persist pending attempts, use merchant-scoped idempotency keys
and reconcile against a bank reference.

## D19 - Bank concurrency and measured local capacity

A semaphore limits each instance to 32 simultaneous payments by default. A permit covers
the bank call and map write and is released in `finally`. GET bypasses the limit.
Immediate rejection frees servlet threads for lookups while a slow bank can cause many
busy responses. A sampled INFO event records at most one busy ID per ten seconds.

The optional [load test](../README.md#local-load-test) uses a limit of eight and 10%
invalid POSTs. After 50 warmup transactions it runs 300 healthy transactions with four
clients, 400 with 32 clients and a 100 ms bank delay, then 100 with four clients.
Each transaction retrieves its payment or a known seed. Rates include GETs and errors.
The test checks recovery and bank concurrency without a machine-specific latency target.