# Progress and continuation

Updated: 2026-12-15 (Europe/Tallinn).

## Current state

- User authorized fixing the P5/full-implementation review finding, with regression tests and
  updated documentation. Branch: `P5/payment-gateway`, based on committed P5 at `40a5bb2`.
  The checkout and index were clean when this fix session began. Check live Git before
  continuing; these identifiers are a session snapshot.
- P0-P5 and the final review fix are implemented and verified. The outstanding JDK bank-header
  logging path is now guarded, including when root logging is DEBUG/TRACE.
- This session's fixes remain uncommitted. No commits, pushes, pull requests, or staging
  changes were made. No blocker remains for the requested fix.

## Implementation checklist

- [x] P0: baseline, assignment/simulator inspection, plan, decisions, and working instructions.
- [x] P1: safe models, strict JSON handling, and clock-based validation; review fixes.
- [x] P2: acquiring-bank client, finite configuration, technical failures; review fixes.
- [x] P3: POST processing, safe storage, GET round trips, negotiation/logging fixes.
- [x] P4: explicit rejection, safe details, HTTP mappings, malformed-ID/server logging fixes.
- [x] P5: runnable README, shell-specific examples, final clean build, simulator demonstration.
- [x] P5 review fix: real JDK transport logging guard and full-context regression coverage.

See [the plan](implementation-plan.md) for requirements and acceptance checks, and
[design decisions](decisions.md) for the delivered contracts and tradeoffs.

## This session's changes

- Held the exact `sun.net.www.protocol.http.HttpURLConnection` category at INFO. The JDK
  previously logged raw response headers before the client could sanitize the resulting
  exception. Existing Spring/Tomcat guards, other verbose diagnostics, warnings, and errors
  remain available. No payment-processing or HTTP-error contract changed.
- Added `PaymentBankTransportIntegrationTest`: a real JDK HTTP server bound to loopback on a
  random port returns a malformed Content-Type containing synthetic PAN/CVV. The production
  HTTP client is exercised through MockMvc/controller/service; only the repository is spied.
  No `MockRestServiceServer` bypasses transport logging.
- At root INFO/DEBUG/TRACE, the regression requires safe 502 JSON, no Location/ID or repository
  interaction, exactly one bank request, and no sensitive header data in log events/exception
  diagnostics. DEBUG/TRACE cases also require other verbose Spring events to remain active.
  The fixed clock, synchronized log snapshot, logger restoration, and bank shutdown keep tests
  deterministic and independent of Docker/external bank services.
- Updated README, the acceptance matrix, and
  [D17](decisions.md#d17---p5-jdk-bank-transport-logging-guard). No dependency, analysis exclusion,
  production Java/API, simulator configuration, or repository API was added or changed.

## Verification

The new targeted class reproduced the finding before the production guard: INFO passed;
DEBUG and TRACE failed on the JDK header diagnostic (**two failures among three cases**).
After adding the guard, all three cases passed in the full clean build:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat clean build --no-daemon --offline
```

- **PASS: 417 tests across thirteen classes**, zero failures, errors, or skips. The three new
  real-transport cases extend the 414-test P5 baseline.
- **PASS:** Checkstyle and SpotBugs/FindSecBugs for production/test code, with zero findings,
  analysis errors, or missing classes. All twelve build tasks executed after `clean`.
- Executable and plain JARs were produced under `build/libs/`. The executable JAR was used for
  the post-fix simulator smoke below. JDK 17.0.8 and wrapper 8.2.1 were used here.
- Local documentation links/anchors, Markdown fences, changed-file formatting/EditorConfig,
  and `git diff --check` were verified. The Git index remains empty and HEAD is `40a5bb2`.
- `.editorconfig`, `imposters/`, `docker-compose.yml`, dependencies, production Java, and analysis
  filters remain unchanged. No global JDK, execution-policy, or Git settings were changed.

Targeted regression command:

```powershell
.\gradlew.bat test --tests '*PaymentBankTransportIntegrationTest' --no-daemon --offline
```

## Post-fix simulator smoke

Docker Engine 25.0.3 was running; no simulator container existed. Ran the unchanged
`bbyars/mountebank:2.8.1` simulator with `docker compose up -d bank_simulator` and the rebuilt
executable JAR bound to `127.0.0.1:8091`, using the default bank URL `http://localhost:8080`.
Port 8090 belonged to another process and was left untouched. Generated expiry: **01/2027**.

| Scenario | Actual outcome | Bank interaction |
| --- | --- | --- |
| Ending 1 | 201 Authorized; exact POST/GET equality | One POST call; none for GET |
| Endings 2/4/6/8 | Four 201 Declined responses; exact POST/GET equality | One call per POST; none for GET |
| Ending 0 | 503, fixed unavailable message, no ID/Location | One call |
| Invalid card | 400 Rejected, no ID/Location | None |
| Unknown UUID | 404, `Page not found` | None |

**All thirteen live checks passed**, making exactly six bank requests as measured by the
simulator counter. All final outcomes contained exactly the seven safe fields, matching
metadata, a gateway UUID, and leading-zero last-four strings. Prior P5 verification also
covered all five odd endings, negotiation, binding errors, OpenAPI/Swagger, bank shutdown,
PowerShell 7, and Git Bash; those broader runs remain historical evidence for `40a5bb2`.

Stopped the owned gateway process and ran `docker compose down` to remove this session's
simulator container/network. The original process on 8090 was preserved; Docker Desktop
remains running. Current ignored smoke summaries are in `build/p5-review-smoke-results.json`
and gateway logs in `build/p5-review-gateway.*.log`. The clean build removed the older P5
ignored artifacts; these current files contain no raw bank response or full request body.

## Scope and next task

The assignment's functional requirements remain covered. Storage is immutable, thread-safe,
process-local, and non-durable. Repeated POSTs are independent attempts; a bank outcome may
be unknown after a lost response/crash. Idempotency, durable reconciliation, database
infrastructure, merchant authentication, and deployment remain outside the assessment scope.
No load test or complete dependency CVE audit was performed.

The inherited shell `JAVA_HOME` points to Java 8. Select the installed JDK 17 for each shell;
README sets both `JAVA_HOME` and `PATH` for wrapper/direct-JAR use and separates PowerShell
from Bash syntax. The earlier optional Windows PowerShell 5.1 script-file probe was blocked
by local execution policy; no policy was changed. PowerShell 7 and Git Bash demos were
verified during P5 and were not repeated for this logger-only fix.

Next: review this fix's diff and prepare submission when requested. A suitable commit subject
is `fix: prevent sensitive bank headers from reaching transport logs`. Do not commit unless
asked, or push/open a pull request against `cko-recruitment`. No implementation phase is pending.