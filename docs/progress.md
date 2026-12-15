# Progress and continuation

Updated: 2026-12-15 (Europe/Tallinn).

## Current state

- User authorized the P4 review fixes, with regression tests and updated documentation.
- Branch: `P4/payment-gateway`; P4 is committed at `d3e01be` on top of `e8acc91` (P3 merge).
  The checkout and Git index were clean when this fix session began. Check live Git before
  continuing; these identifiers are a session snapshot.
- P4 is implemented and verified: explicit rejected responses, safe validation details,
  technical bank HTTP mapping, and safe malformed-ID/not-found responses.
- The review's malformed-ID logging finding is fixed and verified on embedded Tomcat.
- This session's review fixes remain uncommitted. No commits, pushes, pull requests, or
  staging changes were made.

## Implementation checklist

- [x] P0: inspect assignment/starter/simulator, establish baseline, prepare plan.
- [x] P1: safe models, strict JSON handling, and request validation.
- [x] P1 review fixes: dependencies, JSON completion, handoff, and regression tests.
- [x] P2: acquiring bank client, validated configuration, and deterministic contract tests.
- [x] P2 review fixes: numeric-header sanitization and response-read timeout classification.
- [x] P3: POST processing, safe storage, and GET round trips.
- [x] P3 review fixes: response negotiation before processing and framework logging guards.
- [x] P4: complete rejection/technical-error contracts and HTTP boundary coverage.
- [x] P4 review fixes: GET negotiation and sensitive Spring/Tomcat request logging guards.
- [ ] P5: full runnable README, simulator demo, and final review.

See [the plan](implementation-plan.md) for acceptance checks and
[design decisions](decisions.md) for contracts, assumptions, and trade-offs.

## P4 review fixes

- GET now declares JSON, matching POST. XML/plain-text/PDF-only `Accept` headers return 406
  before UUID conversion or repository access. This prevents a failed JSON exception response
  from falling back to framework warnings containing the raw ID. Missing `Accept`, JSON,
  and wildcard requests preserve normal 200/400/404 outcomes.
- Held the production dispatcher at INFO to prevent raw-URI DEBUG/TRACE logging. Actual root
  TRACE checks also exposed Tomcat's `Http11InputBuffer` and `AuthenticatorBase`; both exact
  categories are guarded at INFO. The two existing MVC guards remain in place.
- Added 42 embedded-server cases for malformed/blank/unknown IDs, authorized/declined records,
  incompatible/supported media types, and parent web/root DEBUG and TRACE. Tests capture
  gateway/server events and exception text, require other verbose web events to remain active,
  and restore logger state. All GETs prohibit bank calls/writes; incompatible formats also
  prohibit repository reads. The test caller's wire logger is quieted only in test configuration.
- Updated the API documentation, acceptance matrix, and
  [D15](decisions.md#d15---p4-lookup-negotiation-and-request-logging). No dependency, analysis
  exclusion, production repository API, or exception-body change was needed.

## P4 implementation retained

- Added immutable `RejectedPaymentResponse` and `ValidationError` records. Invalid POST bodies
  return HTTP 400, `status: Rejected`, and the fixed message `Payment request is invalid`.
  There is no ID or payment record.
- Validation errors expose only API field names and application-controlled messages. Java
  names map to snake_case; `expiry` represents combined month/year violations. Details are
  deduplicated and sorted, and the response defensively copies its list. Rejected values,
  binding results, constraint attributes, and exception diagnostics are excluded.
- JSON syntax/type/coercion/overflow failures return the same rejected status/message without
  field details. Both validation and binding failures stop before a bank call or save.
- Mapped sanitized bank reasons: unavailable -> 503, local timeout -> 504, invalid response
  -> 502. Technical errors have a fixed message only, without a payment status or ID.
  The existing bank client and service retain their single-attempt/no-save behavior.
- Added fixed-message HTTP 400 handling for unparseable payment IDs. A whitespace-only ID
  becomes a missing variable after conversion in Spring 6.0.13; its initial targeted case
  exposed HTTP 500 and now explicitly returns 400. Genuine missing bindings retain 500
  with a generic message, and the existing unknown-ID 404 body remains `Page not found`.
- Removed application stack-trace logging for expected not-found outcomes. Preserved the
  P3 JSON-response negotiation gate and class-level INFO guards on sensitive MVC diagnostics.
- Added 105 full-context API cases for required/null/blank fields, validation boundaries,
  class-level expiry errors, deterministic field details, scalar/overflow/document errors,
  next-month rollover/long amounts, bank statuses and transport failures, invalid bank bodies
  and headers, response-read timeout, malformed IDs, and unknown IDs. Rejections permit no
  bank request; technical failures expect exactly one. All unsuccessful paths prohibit writes.
- Shared the fixed UTC test configuration between the processing/error integration classes.
  Existing success, GET, verbose-log, and masking regressions remain active. No production
  repository API, dependency, framework/tool upgrade, or analysis exclusion was added.
- Updated README error examples and decisions. See
  [D14](decisions.md#d14---p4-rejection-details-and-technical-http-failures).

## Existing behavior retained

- Strict JSON scalar/document handling; required fields; ASCII PAN/CVV rules; GBP/USD/EUR;
  positive long amounts; strictly future combined expiry; maximum expiry year 9999.
- POST creates authorized and declined records only after a definitive bank decision,
  returning HTTP 201 and a relative `Location`. GET returns the same seven safe fields
  without another bank call. In-memory records remain immutable and process-local.
- The bank client retains finite configurable timeouts, strict bank decisions, no retries,
  and sanitized exceptions without raw bank bodies/causes. An upstream HTTP 504 maps to 502;
  a local transport/read timeout maps to 504. See
  [D10](decisions.md#d10---p2-transport-configuration-and-safe-technical-failures) and
  [D11](decisions.md#d11---p2-response-reading-failures).
- Unsupported POST/GET response formats fail before binding, repository access, bank/write.
  Five sensitive Spring/Tomcat logger categories stay at INFO when parent/root logging is
  DEBUG/TRACE. Retain these guards when changing settings. See
  [D15](decisions.md#d15---p4-lookup-negotiation-and-request-logging).
- Tomcat core, EL, and WebSocket remain constrained to 10.1.63; the test-only loopback trailer
  regression remains in place. See [D9](decisions.md#d9---fix-the-p1-review-findings).

## Verification

With JDK 17, the full check passed:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat check --no-daemon --offline
```

- **414 tests across twelve classes**, with zero failures, errors, or skips. The 42 new
  lookup regressions extend the 372-test P4 baseline; all previous phase tests remain green.
- Before the production fix, the initial targeted class reproduced 19 failures among 34 cases.
  All 34 passed after the fix; eight further combinations also verify incompatible formats
  under verbose logging. The first full check found one overlong test line and an overly
  broad helper exception declaration; both were corrected without exclusions.
- `checkstyleMain`, `checkstyleTest`, `spotbugsMain`, and `spotbugsTest` passed. Both SpotBugs
  reports confirm FindSecBugs is enabled, with zero unexcluded findings, analysis errors,
  or missing classes. Production checks passed after the code changes; the final command
  reused those unchanged results and reran all tests and test-code analysis after corrections.
- Documentation links/anchors, changed-file whitespace/EditorConfig, Java line lengths,
  and `git diff --check` were verified. The Git index remains empty and HEAD is still `d3e01be`.
- `.editorconfig`, `imposters/`, dependencies, and framework/tool versions remain unchanged.
- Tests require no Docker or live bank; the new server binds only to loopback on a random
  port. Final `clean build` and the live simulator smoke sequence remain P5. No complete
  dependency CVE audit was performed.

Targeted lookup regressions:

```powershell
.\gradlew.bat test --tests '*PaymentLookupIntegrationTest' --no-daemon --offline
```

## Quality/security checks

`check`/`build` run Checkstyle and SpotBugs with FindSecBugs for production and test code;
findings fail verification. Filters remain limited to endpoint inventory, deliberate shared
constructor injection, and one exact loopback protocol-test method. The native application
BOM isolates analysis dependencies. See [D8](decisions.md#d8---local-quality-and-security-gates)
and the [README](../README.md#quality-and-security-checks) for rationale and reports.

## Local environment

The shell defaults to Java 8 through `JAVA_HOME`; select the installed JDK 17 at
`C:\Program Files\Java\jdk-17` in the current PowerShell process as above. README supplies
Git Bash syntax. The ignored IntelliJ Gradle setting selects SDK `17`; project SDK and
Gradle JVM are separate settings. Reload Gradle after changing the latter.

Previous IDE plugin imports cleared after **Sync All Gradle Projects**; the Checkstyle DTD
was registered with **Alt+Enter > Fetch external resource**. No inspection was disabled.

## Next task

When P5 is requested:

- Complete README startup instructions for JDK 17, wrapper commands, the unchanged Docker
  simulator, gateway port 8090, bank port 8080, environment overrides, and OpenAPI.
- Add copyable synthetic authorized/declined/unavailable/rejected and GET examples. Generate
  a future expiry when preparing runnable examples. Include unsupported response negotiation
  and the error shapes now implemented in P4.
- Run `clean build`, including all quality/security checks. If Docker is available, run the
  supplied simulator smoke sequence: odd final digit -> create + retrieve; 2/4/6/8 -> declined
  + retrieve; 0 -> 503; invalid input -> rejected; unknown ID -> 404. Record actual outcomes.
- Inspect the final diff for leaked data, unnecessary dependencies, and unrelated changes.
  Review the in-memory/unknown-bank-outcome limitations and align decisions with the result.
- Follow the recruiter's submission instructions. Do not push or open a PR against
  `cko-recruitment`, and do not commit unless the user asks.

No additional user input blocks the next phase; continue within the scope the user authorizes.

## Handoff format for subsequent sessions

Replace this snapshot instead of appending a transcript. Record branch and scope, completed
slices, exact verification commands/results, blockers, and the next concrete task. Keep
implementation state here and rationale in the decision log.