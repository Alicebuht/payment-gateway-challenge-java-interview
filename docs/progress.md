# Progress and continuation

Updated 2026-12-15 (Europe/Tallinn).

## Current state

PR #7 merged P7 into `dev` at `d6c5f3e`. The fork's default branch is `dev`.
`git ls-remote --symref origin HEAD` confirmed the remote default, and a fresh clone
without a branch argument checked out that revision with the P7 changes. Reviewers
can use the repository URL directly.

The local `P7/retry-after-header` branch adds `Retry-After: 1` to retryable 503s only.
The header follows the response body's `retryable` flag. The README, OpenAPI and D18
describe the one-second wait. These changes remain uncommitted.

## Decisions and review follow-up

- P0 through P6 cover validation, redaction, acquiring-bank integration, processing, lookup,
  and bank failure diagnostics. See [the plan](implementation-plan.md) and [decisions](decisions.md).
- P7 bounds concurrent payment processing with a configurable semaphore, default 32.
  GET bypasses it. Admission fails immediately so callers waiting for capacity do not tie
  up servlet threads. We kept the original in-memory store and added an opt-in load test.
- A connection refusal, DNS failure or initial TLS handshake failure maps to `CONNECT_FAILED`.
  Like a busy gateway, it returns 503 with `outcomeUnknown: false` and `retryable: true`.
  A bank-generated 503, lost response or timeout stays unknown and unsafe to retry.
  No failure creates a payment, and the gateway never retries automatically.
- The gateway samples a busy attempt UUID at INFO at most once per ten seconds per instance.
  Bank failures still have one matching WARN each. The two affected MockMvc tests disable
  automatic request dumps on assertion failure to keep synthetic card data out of test logs.
- The [reviewer overview](../README.md#for-reviewers) links to the demo and load test.
  [D18](decisions.md#d18---unknown-outcomes-and-attempt-diagnostics) describes a production
  reconciliation path. [D19](decisions.md#d19---bank-concurrency-and-measured-local-capacity)
  explains why a brief wait was omitted and why stored payments remain available until restart.
- The assignment requires a future month and year, so the current UTC month remains invalid.
  The shared status enum still supports Rejected, which the payment constructor forbids in
  storage. The existing GET 404 message is preserved for compatibility.

## Verification

The inherited shell uses Java 8. The following commands used JDK 17 and wrapper 8.2.1.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat clean build loadTest --no-daemon --offline
```

The clean build passed on the default checkout and again with the P7 follow-up. Both runs passed
445 tests across 16 classes and the load test, with no skips or Checkstyle, SpotBugs
or FindSecBugs findings. Before the fix, the new assertions failed for capacity,
connection refusal, DNS and TLS setup. The tests also check that the gateway discards
a bank's own `Retry-After` when the outcome is unknown.

## P7 follow-up load results

Each transaction sends one POST and one GET. After 50 warmup transactions, the run used a
limit of eight and 10% invalid POSTs. The bank simulated a 100 ms delay during overload.

| Phase | Clients | POST 201 / 400 / 503 | Peak bank calls in flight | POST p95 ms | GET p95 ms | HTTP requests/s |
| --- | --- | --- | --- | --- | --- | --- |
| Healthy | 4 | 270 / 30 / 0 | 3 | 13.97 | 8.45 | 609.6 |
| Slow bank | 32 | 59 / 40 / 301 | 8 | 175.61 | 66.85 | 728.4 |
| Recovery | 4 | 90 / 10 / 0 | 3 | 7.40 | 4.09 | 1111.8 |

All 800 measured lookups returned 200. The 419 measured bank calls matched 419 created
payments. During overload, 301 of 360 valid submissions received a busy response.
All 90 valid submissions succeeded in recovery.

The gateway, bank stub and clients share one JVM. Rates include GETs and expected error
responses. POST latency combines statuses. These short runs illustrate local behavior only.
See `build/reports/loadTest/results.json` and `build/reports/tests/loadTest/`.

## Packaged gateway

Ran the P7 follow-up JAR on loopback with `docker compose up -d bank_simulator`. Ending 0
returned 503 without `Retry-After`. A separate run targeting a closed loopback port
returned 503 with `Retry-After: 1`. Both responses had the expected flags, and both
attempt IDs returned 404 on lookup. The generated OpenAPI documented the optional header.

Ending 1 authorized and endings 2/4/6/8 declined. Each POST returned 201 with seven safe
fields and an identical GET. An invalid card returned 400. None included retry guidance.
Stopped both gateway processes and ran `docker compose down`.

## Next task

Review the uncommitted P7 follow-up before deciding whether to include it in the submission.
The current implementation uses one process with unbounded, non-durable storage. Durable
reconciliation, merchant authentication and deployment are outside the assessment scope.