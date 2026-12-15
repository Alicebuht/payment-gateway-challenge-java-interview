# Progress and continuation

Updated: 2026-12-15 (Europe/Tallinn).

## Current state

- User authorized P5 on its phase branch. Branch: `P5/payment-gateway`, created from clean
  `dev` at `fedce75` (P4 merge). P4 and its review fixes are committed at `d3e01be` and
  `78a6e94`. Check live Git before continuing; these identifiers are a session snapshot.
- P0-P5 are complete: implementation, review fixes, runnable documentation, final clean build,
  live simulator demonstration, and final diff review.
- P5 changes remain uncommitted. No commits, pushes, pull requests, or staging changes were made.
- No blocker remains for the requested phase. The next step is user review and submission
  preparation; do not begin additional features or commit unless requested.

## Implementation checklist

- [x] P0: baseline, assignment/simulator inspection, plan, decisions, and working instructions.
- [x] P1: safe models, strict JSON handling, and clock-based validation; review fixes.
- [x] P2: acquiring-bank client, finite configuration, and technical-failure classification;
  header-parsing/response-read review fixes.
- [x] P3: POST processing, safe storage, GET round trips, and response-negotiation/logging fixes.
- [x] P4: explicit rejection, safe field details, technical HTTP mappings, malformed-ID handling,
  and real-server negotiation/logging regressions.
- [x] P5: runnable README, shell-specific examples, final clean build, simulator smoke, and review.

See [the plan](implementation-plan.md) for requirements and acceptance checks, and
[design decisions](decisions.md) for the delivered contracts and tradeoffs.

## P5 changes

- Replaced the starter README with a complete guide: JDK 17 and wrapper setup, clean build,
  unchanged Docker simulator, wrapper/JAR startup, ports, configuration overrides, OpenAPI,
  API/error contracts, diagnostics, assessment limits, and shutdown instructions.
- Added separate PowerShell and Bash demos using synthetic cards and January of the next
  UTC year. Both follow returned `Location` headers for authorized/declined retrieval and
  demonstrate unavailable/rejected/bad-ID/not-found/incompatible-format responses.
- The final runtime review found POST success incorrectly advertised as 200 in generated
  OpenAPI. Added the existing Swagger `ApiResponse` annotation for 201; the runtime contract,
  dependencies, and payment processing are unchanged. Verified the resulting Payment schema.
- Updated [D16](decisions.md#d16---p5-runnable-examples-and-final-verification) with demonstration
  and verification choices. No new test framework, normal test case, or demo infrastructure
  was added; existing behavior tests and actual documentation/simulator runs verify this phase.

## Final build verification

Executed after the OpenAPI correction:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat clean build --no-daemon --offline
```

- **PASS: 414 tests across twelve classes**, zero failures, errors, or skips.
- **PASS:** Checkstyle and SpotBugs/FindSecBugs for production and test code; zero findings,
  analysis errors, or missing classes. All twelve build tasks executed after `clean`.
- Executable and plain JARs were produced under `build/libs/`. The executable
  `payment-gateway-challenge-java-0.0.1-SNAPSHOT.jar` was used for the final live verification.
- The offline flag used the existing dependency cache; README uses the normal online command
  so a first checkout can download dependencies. JDK 17.0.8 and wrapper 8.2.1 were used here.

## Simulator and documentation verification

Docker CLI/Compose were installed but the daemon was initially stopped. Started Docker Desktop,
then ran the unchanged simulator with:

```text
docker compose up -d bank_simulator
```

Docker Engine 25.0.3 / Compose 2.24.6 used the supplied `bbyars/mountebank:2.8.1` image.
The gateway default port 8090 already belonged to another process, so verification used:

```text
java -jar build/libs/payment-gateway-challenge-java-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=8091 --bank.base-url=http://localhost:8080
```

The README demos were executed as written with only their gateway URL changed to port 8091.
PowerShell 7 and Git Bash both passed on the final JAR; each demo made exactly three bank
requests. Bash syntax was also checked with `bash -n`. A Windows PowerShell 5.1 script-file
probe was blocked by the machine's execution policy; that optional probe is not claimed as
verified, and no policy was changed. The copied PowerShell demo was verified in PowerShell 7.

A separate live harness made **28 checks while the bank was running**. Simulator request-counter
comparisons verified the bank interactions below. It generated expiry **01/2027** at execution.

| Scenario | Actual outcome | Bank interaction |
| --- | --- | --- |
| Endings 1/3/5/7/9 | Five 201 Authorized responses; each exact POST/GET round trip passed | One call per POST; none for GET |
| Endings 2/4/6/8 | Four 201 Declined responses; each exact POST/GET round trip passed | One call per POST; none for GET |
| Ending 0 | 503, fixed unavailable message, no ID/Location | One call |
| Invalid card, numeric PAN, trailing JSON | 400 Rejected, safe response, no ID/Location | None |
| Malformed sensitive ID | 400, fixed safe message | None |
| Unknown UUID | 404, `Page not found` | None |
| Unsupported POST/GET response formats | 406 before processing | None |
| `/v3/api-docs` and Swagger UI | Both 200; POST schema advertises 201 and Payment | None |

All nine final-outcome responses contained exactly the seven safe fields, a gateway UUID,
leading-zero last-four strings, and unchanged metadata. The 28 checks made exactly ten bank
calls. Technical failure responses had only the fixed message; rejected responses had the
explicit Rejected status. No raw bank content or full PAN was returned.

After `docker compose down`, **two more checks passed**: the existing payment still returned
200 with identical metadata, and a new POST returned the safe connection-failure 503.
Final gateway logs contained none of the full synthetic PANs or request/bank-body field markers.
Local, ignored evidence is in `build/p5-smoke-results.json` and `build/p5-gateway.*.log`;
`clean` removes it. No raw bank response or full request body is saved in that evidence.

Stopped only the owned gateway process and removed the simulator container/Compose network.
The original process on 8090 was untouched. Docker Desktop remains running after its startup.

## Final review and limits

- Reviewed the full P5 diff and relevant controller/service/client/validation/storage paths
  against the acceptance matrix. Only README, this handoff, the decision log, and the
  two-line OpenAPI metadata correction changed from `fedce75`.
- `.editorconfig`, `imposters/`, `docker-compose.yml`, dependencies, analysis filters, and
  application behavior remain unchanged. Documentation links/anchors, formatting, and
  `git diff --check` were verified; the Git index is empty and HEAD remains `fedce75`.
- Invalid requests stop before bank calls; only definite authorization/decline creates a safe
  immutable record. The no-save/no-retry technical paths retain their existing automated
  tests. Real simulator counters additionally verify one attempt and bank-free rejection/GET.
- Local timeout 504 and malformed-upstream 502 remain covered by automated boundary tests;
  the unchanged simulator smoke does not manufacture those cases.
- In-memory storage disappears on restart and is local to one process. A bank outcome can be
  unknown after a lost response/crash; repeated POSTs are independent attempts. Idempotency,
  durable reconciliation, database infrastructure, authentication, and deployment remain
  outside the assessment scope. No load test or complete dependency CVE audit was performed.

## Local environment and next task

The shell's inherited `JAVA_HOME` points to Java 8. README selects both `JAVA_HOME` and `PATH`
in each terminal so wrapper and direct-JAR commands use JDK 17; `java -version` was verified.
It also includes distinct Git Bash syntax and IDE Gradle-JVM troubleshooting. No global JDK,
execution-policy, or Git configuration was changed.

Next: review the P5 diff and the delivered demonstration guide. A suitable commit subject,
if the user requests a commit, is `docs: document and verify payment gateway assessment`.
Follow the recruiter's submission instructions; do not push or open a pull request against
`cko-recruitment`, and do not commit unless asked. No further implementation phase is pending.