# Progress and continuation

Updated: 2026-12-15 (Europe/Tallinn).

## Current state

- User authorized fixes for both P3 review findings (F1/F2), with regression tests and
  updated documentation, on the existing `P3/payment-gateway` branch.
- P3's initial implementation is committed at `a11f0b2`, following the P2 merge `a382073`.
  P2 and its review fixes are committed at `d605df0`; P1 is also included. Check live Git
  before continuing; these identifiers are a session snapshot.
- P3 is implemented and verified: POST validates, calls the bank, stores a safe final outcome,
  and returns a retrievable payment. Basic safe HTTP 400 handling was brought forward to
  protect the new endpoint. Complete rejection/technical-error responses remain P4.
- This session's review fixes remain uncommitted. No commits, pushes, pull requests, or staging
  changes were made. The checkout and Git index were clean when this fix session began.

## Implementation checklist

- [x] P0: inspect assignment/starter/simulator, establish baseline, prepare plan.
- [x] P1: safe models, strict JSON handling, and request validation.
- [x] P1 review fixes: dependencies, JSON completion, handoff, and regression tests.
- [x] P2: acquiring bank client, validated configuration, and deterministic contract tests.
- [x] P2 review fixes: sanitize numeric-header failures and classify response-read timeouts.
- [x] P3: POST processing, safe storage, and GET round trips.
- [x] P3 review fixes: reject unsupported response formats before processing; guard verbose logs.
- [ ] P4: complete rejection/technical-error contracts and HTTP boundary coverage.
- [ ] P5: full runnable README, simulator demo, and final review.

See [the plan](implementation-plan.md) for slice definitions and acceptance checks, and
[design decisions](decisions.md) for the contract and assumptions.

## P3 changes

- Added `POST /payment` with `@RequestBody` and `@Valid`. The controller returns HTTP 201 and
  `Location: /payment/{id}` for both authorized and declined bank results.
- Replaced `PaymentGatewayService.processPayment`'s UUID-only stub with one bank call followed
  by UUID generation, last-four derivation, immutable `Payment` construction, and one save.
  The service returns the same safe value that it stores. It expects validated input.
- Bank failures propagate before storage; the service adds no retry. Separate payment attempts
  receive separate UUIDs. The bank's code remains inside its client interaction.
- Preserved GET and the thread-safe repository. Retrieval returns the same seven safe fields
  without another bank call. No database or new repository API was added.
- Added fixed-message HTTP 400 handling for validation and JSON-binding failures. It does not
  log or retain exception details that can contain card values. This is a minimal P4 safety
  prerequisite for exposing POST; `Rejected`, field/global errors, and bank HTTP mapping are
  still pending. See [D12](decisions.md#d12---p3-payment-creation-and-the-validation-boundary).
- Added full-context POST -> stored value -> GET tests for both final outcomes. They exercise
  production serialization, validation, service, bank client, and repository, stubbing only
  bank HTTP. They verify the exact bank request, leading zeroes, amounts above the old integer
  range, distinct gateway/bank IDs, 201/location, exactly seven response fields, one save,
  and matching GET JSON. Resetting bank expectations before GET prohibits another bank call.
- Added HTTP rejection samples for PAN/CVV field errors, current-month combined expiry,
  a numeric PAN, malformed JSON, and trailing JSON. They verify no bank call/write and no
  sensitive response/request-time log output. An injected fixed UTC clock avoids date drift.
- Added service tests for bank-before-store ordering, the same saved/returned immutable value,
  separate IDs, and no repository interaction or retry for all three typed bank failures.
- Updated README API information, decisions, and the constructor-specific SpotBugs filter
  to match the service's repository/bank injection signature. No new exclusion pattern or
  dependency was introduced.

## P3 review fixes

- F1: POST now declares `application/json` as its producible media type. XML, plain-text,
  and PDF response requests receive 406 during handler selection, before bank calls or writes.
  Missing, JSON, and wildcard `Accept` retain the authorized/declined creation and GET flow.
- F2: the two framework categories that can log raw validation/binding diagnostics are kept
  at INFO, even when parent/root logging is verbose. Tests capture structured log messages
  and exception details at parent DEBUG/TRACE, verify sensitive values are absent, and prove
  other verbose diagnostics remain active. Logger state is restored after every case.
- All seven focused regression cases failed against the reviewed code before the fixes:
  three detected unexpected bank calls and four detected raw values in framework diagnostics.
  The expanded success matrix adds four more cases for supported response formats.
- No dependency or analysis exclusion was added. The README and acceptance matrix now record
  these boundaries. See [D13](decisions.md#d13---p3-response-negotiation-and-framework-logging-guards)
  for the trade-offs and operational logging policy.

## Existing behavior retained

- Required fields, ASCII PAN/CVV rules, GBP/USD/EUR, positive long amounts, strictly future
  combined expiry with a UTC `Clock`, and the four-digit expiry-year limit of 9999.
- Shared Jackson configuration rejects coerced scalars and trailing JSON values/garbage.
  The safe immutable `Payment` and concurrent repository retain neither full PAN nor CVV.
- The P2 bank client retains finite configurable timeouts, strict bank decisions, single
  attempts, and sanitized `UNAVAILABLE`, `TIMEOUT`, and `INVALID_RESPONSE` failures.
  See [D10](decisions.md#d10---p2-transport-configuration-and-safe-technical-failures) and
  [D11](decisions.md#d11---p2-response-reading-failures).
- Embedded Tomcat core, EL, and WebSocket remain constrained to 10.1.63. The test-only loopback
  HTTP regression for chunked-request trailers remains in place. See
  [D9](decisions.md#d9---fix-the-p1-review-findings) for its scope and limits.

## Verification

With JDK 17, the following full build passed:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat build --no-daemon --continue --offline
```

- **267 tests across ten classes**, with zero failures, errors, or skips. The review fixes
  add 11 cases to the 256-test P3 baseline: three unsupported formats, four supported-format
  success cases, and four DEBUG/TRACE validation/binding cases.
- `checkstyleMain`, `checkstyleTest`, `spotbugsMain`, and `spotbugsTest` passed. Both SpotBugs
  reports confirm FindSecBugs is enabled, with zero unexcluded findings, analysis errors,
  or missing classes. Executable and plain JARs were produced.
- Local documentation links/anchors, changed-file whitespace/EditorConfig, Java line lengths,
  XML configuration, and `git diff --check` were checked. No files are staged; HEAD remains
  the initial P3 commit `a11f0b2`.
- `.editorconfig`, `imposters/`, framework/tool versions, and dependencies remain unchanged.
- Tests use no Docker or live bank. The supplied simulator was not started for P3; its smoke
  sequence remains P5. Before final submission, run `clean build` and the simulator checks
  if Docker is available.

Targeted P3 tests:

```powershell
.\gradlew.bat test --tests '*PaymentGatewayServiceTest' --tests '*PaymentProcessingIntegrationTest'
```

## Quality/security checks

`check`/`build` run Checkstyle and SpotBugs with FindSecBugs on production and test code;
findings fail verification. The existing filters remain limited to endpoint inventory,
intentional constructor injection, and one exact loopback protocol-test method. The native
application-scoped Spring Boot BOM continues to isolate analysis dependencies. See
[D8](decisions.md#d8---local-quality-and-security-gates) for the decisions and report locations
in the [README](../README.md#quality-and-security-checks). These checks are not a complete
vulnerability audit.

## Local environment

The shell defaults to Java 8 through `JAVA_HOME`; select the installed JDK 17 at
`C:\Program Files\Java\jdk-17` in the current PowerShell process as above. README supplies
Git Bash syntax as well; PowerShell assignment does not work in Bash.

The ignored IntelliJ Gradle setting selects SDK `17`. Project SDK and Gradle JVM are separate;
reload Gradle after changing the latter. Previous unresolved plugin imports cleared after
**Sync All Gradle Projects**; the Checkstyle DTD was registered with **Alt+Enter > Fetch
external resource**. No IDE inspection was disabled.

## Next task

When P4 is requested, complete `CommonExceptionHandler` and the safe error DTOs according to
[D6](decisions.md#d6---errors-and-rejection-semantics):

- Add explicit `status: Rejected` for invalid payment bodies, with safe optional field/global
  errors. Handle class-level expiry violations as well as field violations; never echo
  rejected values or raw framework exception text.
- Map `BankClientException` reasons to 503/504/502, preserving unavailable/timeout/invalid
  response distinctions. Technical errors have neither a payment status nor an ID.
- Add safe malformed-UUID handling while preserving the existing unknown-ID 404 behavior.
- Complete the HTTP acceptance matrix for missing/null/blank fields, numeric/type boundaries,
  malformed/trailing JSON, bank failures, and masking. Verify no bank call on rejection,
  no save for rejection or technical failure, and no retry.
- Keep the P3 success/GET contract and all P1/P2 regressions green. The live simulator demo
  and complete running/error examples remain P5.

No additional user input blocks the next phase; continue within the scope the user authorizes.

## Handoff format for subsequent sessions

Replace this snapshot instead of appending a transcript. Record branch and scope, completed
slices, exact verification commands/results, blockers, and the next concrete task. Keep
implementation state here and rationale in the decision log.