# Progress and continuation

Updated 2026-12-15 (Europe/Tallinn).

## Current state

`P7/payment-gateway` is based on `620af78`. All P7 work, including the review fixes below,
is local and unstaged. No commit, merge, push or pull request was made in this session.

A live `git ls-remote --symref origin HEAD` and a fresh default-branch clone showed that
GitHub selects `dev` at `df607d0`. Its tree matches P6 at `620af78`. The cached local
`origin/HEAD` still points to the starter branch. P7 is absent from that fresh clone.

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

The new tests reproduced the incorrect flags on refusal and missing capacity logs before
the fixes. The final clean build and load test passed with all 13 tasks executed.
All 445 normal tests across 16 classes and the separate load test passed with no skips.
Checkstyle and SpotBugs with FindSecBugs found no issues in main or test code. No new
dependencies or suppressions were introduced. The existing service constructor exclusion
matches its updated signature.

## Observed local load results

Each transaction sends one POST and one GET. After 50 warmup transactions, the run used a
limit of eight and 10% invalid POSTs. The bank simulated a 100 ms delay during overload.

| Phase | Clients | POST 201 / 400 / 503 | Peak bank calls in flight | POST p95 ms | GET p95 ms | HTTP requests/s |
| --- | --- | --- | --- | --- | --- | --- |
| Healthy | 4 | 270 / 30 / 0 | 2 | 17.55 | 10.47 | 493.6 |
| Slow bank | 32 | 61 / 40 / 299 | 8 | 172.87 | 72.14 | 704.5 |
| Recovery | 4 | 90 / 10 / 0 | 3 | 16.31 | 5.13 | 768.3 |

All 800 measured lookups returned 200. The 421 measured bank calls matched 421 created
payments. During overload, 299 of 360 valid submissions received a busy response and the
test log contained one sampled INFO event. All 90 valid submissions succeeded in recovery.

The gateway, bank stub and clients share one JVM. Rates include GETs and expected error
responses. POST latency combines statuses. These short runs illustrate local behavior only.
See `build/reports/loadTest/results.json` and `build/reports/tests/loadTest/`.

## Packaged gateway

Ran the rebuilt JAR on `127.0.0.1:8091` with the default concurrency limit and bank URL
`http://127.0.0.1:8080`. A real refused connection returned the retryable 503. After
`docker compose up -d bank_simulator`, ending 0 returned the unknown-outcome 503. Both
attempt IDs matched their respective WARNs and returned 404 on lookup. DNS and TLS setup
failures were tested with injected exceptions.

Ending 1 authorized and endings 2/4/6/8 declined. Each POST returned 201 with seven safe
fields and an identical GET. Invalid card rejection, unknown UUID, unsupported POST/GET
formats, Swagger UI and OpenAPI checks passed. The simulator counted six bank calls.
Stopped the test gateway and ran `docker compose down`. Port 8090 was left untouched.

## Next task

Review the P7 diff for submission. When explicitly requested, commit the changes and include
them on the agreed submission branch. Verify the resulting default checkout before sharing.
The current implementation uses one process with unbounded, non-durable storage. Durable
reconciliation, merchant authentication and deployment are outside the assessment scope.