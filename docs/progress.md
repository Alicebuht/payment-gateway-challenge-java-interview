# Progress and continuation

Updated: 2026-12-15 (Europe/Tallinn).

## Current state

- User authorized checking the supplied review and implementing warranted fixes on a new
  branch. Created `P6/payment-gateway` from a clean `dev` at `af8df59`. The preceding P5 fix
  was committed as `3e5e4f5` and merged into `dev` as `af8df59`; the previous handoff was stale.
- P0-P6 are implemented and verified. P6 adds explicit uncertainty and diagnostic references
  to bank failures, safe operational warnings, transport regressions, and naming/docs cleanup.
- This session's changes remain uncommitted. Three new Java files were already staged when
  the IDE inspection follow-up began; those staged entries were preserved. No staging, commits,
  merges, pushes, or pull requests were performed by the assistant. Check live Git before
  continuing; these identifiers are a snapshot.
- The latest follow-up cleans up IDE warnings in test fixtures and documents reflective
  exception-handler entry points. Production Java is unchanged from the verified P6 artifact.
- No implementation blocker remains. The final branch still needs the user's review and
  normal commit/submission workflow when requested.

## Implementation checklist

- [x] P0: baseline, assignment/simulator inspection, plan, decisions, and working instructions.
- [x] P1: safe models, strict JSON handling, and clock-based validation; review fixes.
- [x] P2: acquiring-bank client, finite configuration, technical failures; review fixes.
- [x] P3: POST processing, safe storage, GET round trips, negotiation/logging fixes.
- [x] P4: explicit rejection, safe details, HTTP mappings, malformed-ID/server logging fixes.
- [x] P5: runnable README, shell-specific examples, final clean build, simulator demonstration.
- [x] P5 review fix: real JDK transport logging guard and full-context regression coverage.
- [x] P6: review follow-up, unknown-outcome contract, safe diagnostics, cleanup, and verification.

See [the plan](implementation-plan.md) for requirements and acceptance checks, and
[design decisions](decisions.md) for the delivered contracts and tradeoffs.

## Review dispositions and delivered behavior

| Finding | Resolution |
| --- | --- |
| F0: default branch contains only starter | Stale review evidence. A live `git ls-remote --symref origin HEAD refs/heads/main refs/heads/dev` showed remote HEAD is `dev` at `af8df59342fef0da77ae9390f3c1ba9243299252`, containing P5. No remote setting or branch mutation was needed. Local cached `origin/HEAD` was not changed. |
| F1: unknown outcome presented as an outage | Dropped/unclassified transport I/O now maps to 502; recognized connection/DNS/TLS setup failures remain 503 and timeouts 504. All technical bank failures explicitly return `attemptId`, safe `message`, `outcomeUnknown: true`, and `retryable: false`. |
| F2: silent bank failures | Exactly one service WARN per typed bank failure contains the matching UUID, controlled reason, and monotonic elapsed milliseconds. No throwable, request fields, bank body, or headers are logged. |
| F3: current-month expiry | Kept the documented literal assessment rule: combined expiry must be strictly after the current UTC month. D3 states the difference from conventional end-of-month validity. |
| F4: stale progress | Replaced the prior P5 snapshot with this branch's changes, actual verification, remaining submission work, and next task. |
| F5: excessive historical documentation | Condensed decisions to final choices and limits. Retained concrete security regressions, logger guards, and narrowly scoped analysis exclusions; no gate or protection was weakened. |
| F6: starter naming | Added `PaymentNotFoundException`, renamed the GET method, removed the controller bean name, and made `ErrorResponse` a record. Preserved the external 404 message and the shared API status enum; `Payment` still rejects stored Rejected outcomes. |
| F7: generic HTTP client bean | Named and explicitly qualified `bankRestTemplate` for the bank integration. |

The UUID is allocated before the bank call. It becomes a stored payment ID only after a valid
Authorized/Declined decision. A failed attempt's reference correlates with its warning;
GET returns 404. It is not a bank transaction ID, idempotency key, or durable reconciliation
record. No outgoing bank field/header, retry, or persistence infrastructure was added.

Technical classifications do not prove whether the bank received the request or charged the
card. Conservative uncertainty applies even to recognized setup failures. See
[D18](decisions.md#d18---unknown-outcomes-and-attempt-diagnostics) for the rationale.

README, acceptance checks, and generated OpenAPI now describe the failure contract. The
seven-field successful payment representation, validation/rejection contract, lookup messages,
and required starter files are preserved.

## Automated verification

Selected the installed JDK 17 for every Gradle invocation; the inherited shell JAVA_HOME
points to Java 8. The original P6 implementation and packaged artifact were verified with:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat clean build --no-daemon --offline
```

- **PASS: 428 tests across thirteen classes**, zero failures, errors, or skips.
- **PASS:** Checkstyle and SpotBugs/FindSecBugs for production/test code, with zero findings,
  analysis errors, or missing classes. FindSecBugs is enabled in both XML reports. All twelve
  clean-build tasks executed. Wrapper 8.2.1 and JDK 17.0.8 were used.
- Executable and plain JARs were produced under `build/libs/`. The executable JAR was used
  for the live checks below.
- The nine expanded real-transport cases first failed against the old contract, then passed.
  They cover dropped responses after full request receipt, the configured 500 ms read timeout,
  and malformed sensitive headers at root INFO/DEBUG/TRACE. Each requires one bank call,
  no repository interaction, matching safe response/WARN metadata, and no card-data leakage.
- Four targeted classes passed **200 tests** before the full build. An initial quality run
  identified a log-argument warning and a generic test throws declaration. Using the enum's
  controlled name and the actual IOException declaration fixed both without new exclusions.
- Local documentation links/anchors, Markdown fences, changed-file formatting, and
  `git diff --check` were checked. HEAD remains `af8df59`; the three files staged before the
  inspection follow-up were preserved without staging or unstaging any changes.
- `.editorconfig`, `imposters/`, `docker-compose.yml`, dependencies, application properties,
  and analysis filters remain unchanged. No global JDK, execution-policy, or Git setting changed.

## IDE inspection follow-up

- Moved repository spy declarations to class-level `@SpyBean(PaymentsRepository.class)` and
  constructor-injected final dependencies in the four related integration-test classes. This
  preserves real Spring spies and makes assignment explicit without IDE-specific annotations.
- Added a shared test `CapturingAppender`. Its synchronized snapshot holds the same monitor
  as Logback's `AppenderBase.doAppend`; the bank-transport and lookup tests no longer lock a
  local variable or read the mutable event list outside that snapshot.
- Used Java 17 try-with-resources for the loopback bank exchange, preserving closure on all
  response, drop, timeout, and error paths.
- The six `@ExceptionHandler` methods are Spring entry points, not dead code. Kept their
  implementation unchanged and documented IntelliJ's annotation entry-point setting in README.
  No source suppression, dependency, or analysis exclusion was added. IntelliJ's inspection
  itself was not rerun here; apply the documented setting if those warnings remain in the IDE.
- **PASS:** `.gradlew.bat check --no-daemon --offline` with JDK 17; 428 tests across thirteen
  classes verified, zero failures/errors/skips, and no Checkstyle or SpotBugs/FindSecBugs findings.
  The first follow-up run executed the tests and found one 101-character constructor line.
  Wrapped that line; the final check passed with the already-passing tests up-to-date.
- Production Java/configuration is unchanged by this follow-up, so the packaged-application
  smoke evidence below still applies. Docker was not restarted for these test/docs changes.

## Packaged-application simulator smoke

Docker Engine 25.0.3 was running; no simulator container existed. Ran the unchanged
`bbyars/mountebank:2.8.1` simulator with `docker compose up -d bank_simulator` and the final
executable JAR bound to `127.0.0.1:8091`, using bank URL `http://localhost:8080`.
The existing gateway process on 8090 was left untouched. Generated expiry: **01/2027**.

| Scenario | Actual outcome | Bank interaction |
| --- | --- | --- |
| Ending 1 | 201 Authorized; exact seven-field POST/GET equality | One POST call; none for GET |
| Endings 2/4/6/8 | Four 201 Declined responses; exact POST/GET equality | One call per POST; none for GET |
| Ending 0, twice | Two 503 responses with distinct attempt UUIDs, four safe fields, unknown outcome, no retry/Location | One call each |
| Failed attempt lookup | 404, `Page not found`; no payment record | None |
| Invalid card / unknown UUID | 400 Rejected / 404; original response contracts | None |
| Unsupported POST/GET Accept | 406 before processing | None |
| OpenAPI / Swagger UI | 200; actual 201 success and 400/406/502/503/504 response schemas, UUID/boolean failure fields | None |
| Bank stopped | Existing payment GET still 200; new POST 503 with distinct diagnostic reference | No simulator request |

**All 21 live checks passed**, making exactly seven requests before simulator shutdown as
measured by its counter. Each of the three technical failures produced exactly one matching
WARN with reason and elapsed milliseconds. Gateway logs excluded the synthetic full PAN/CVV,
raw request/bank bodies, and bank secret. Automated loopback tests additionally cover actual
dropped responses and read timeouts; the simulator smoke does not claim to reproduce those.

Ran `docker compose down` and stopped only the owned gateway process after verification.
The original process on 8090 remains running, and Docker Desktop was left running. Ignored
safe evidence is in `build/p6-smoke-results.json` and `build/p6-gateway.*.log`; no raw payment
request or bank response was written to these artifacts.

## Scope and next task

The assignment's functional requirements remain covered. Storage is immutable, thread-safe,
process-local, and non-durable. Repeated POSTs are independent attempts; a bank outcome may
be unknown after a lost response/crash. Idempotency, durable reconciliation, database
infrastructure, merchant authentication, and deployment remain outside the assessment scope.
No load test or complete dependency CVE audit was performed.

README sets both JAVA_HOME and PATH and separates PowerShell from Bash syntax. The P5
PowerShell 7/Git Bash demos were not repeated verbatim; this session verified their documented
HTTP behavior against the final packaged JAR, including the updated failure response.

Next: review the P6 diff and, when explicitly requested, commit and include these changes on
the branch agreed for submission. The live default branch currently contains P5, not these
uncommitted P6 changes. Suggested commit: `fix: expose uncertain payment outcomes and safe diagnostics`.
Do not commit until asked, or push/open a pull request against `cko-recruitment`.