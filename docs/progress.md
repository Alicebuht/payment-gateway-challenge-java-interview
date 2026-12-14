# Progress and continuation

Updated: 2026-12-14 (Europe/Tallinn).

## Current state

- User authorized P2 on `P2/payment-gateway`, relevant tests/documentation, and fixes for
  both subsequent P2 review findings (F1/F2).
- Branch: `P2/payment-gateway`, created from clean `dev` at `1155874` (P1 merge).
  P1 and its review fixes are committed at `c55bcf6` and `f4a1209`. Check live Git before
  continuing; these identifiers are a session snapshot.
- P2's bank client and relevant tests are complete and verified. POST processing,
  payment creation, and public rejection/technical-error responses remain P3/P4.
- All P2 changes remain uncommitted. Some P2 files were already staged when this fix session
  began; the existing index was preserved. This session created no commits, pushes, or pull
  requests and did not stage or unstage files.

## Implementation checklist

- [x] P0: inspect assignment/starter/simulator, establish baseline, prepare plan.
- [x] P1: safe models, strict JSON handling, and request validation.
- [x] P1 review fixes: dependencies, JSON completion, handoff, and regression tests.
- [x] P2: acquiring bank client, validated configuration, and deterministic contract tests.
- [x] P2 review fixes: sanitize numeric-header failures and classify response-read timeouts.
- [ ] P3: POST processing, safe storage, and GET round trips.
- [ ] P4: rejection, technical errors, and complete boundary coverage.
- [ ] P5: runnable README, simulator demo, and final review.

The full slice definitions and acceptance checks are in [the plan](implementation-plan.md).
The working contract and assumptions are in [design decisions](decisions.md).

## P2 changes

- Added `AcquiringBankClient` using the existing configured `RestTemplate`, with separate
  package-private bank request/response records and redacted string output.
- Sends one POST to the configured base path plus `/payments`, with exactly the simulator's
  five fields, string PAN/CVV, integral long amount, and locale-stable `MM/YYYY` expiry.
- Accepts only HTTP 200 with a real boolean decision. Authorized responses require a nonblank
  string code; declines may omit the code or use null/empty. Additional metadata is ignored.
  The client returns only `AUTHORIZED` or `DECLINED`; it stores no payment or bank code.
- Extended shared Jackson configuration to reject coerced boolean decisions. Malformed JSON,
  multiple JSON documents, incompatible content types, and invalid responses are failures.
- Added `BankClientException` with fixed safe messages and `UNAVAILABLE`, `TIMEOUT`, and
  `INVALID_RESPONSE` reasons. Raw bank bodies and upstream exception causes are discarded.
  HTTP 503 and non-timeout I/O failures mean unavailable; local timeouts mean timeout;
  other HTTP statuses and invalid responses mean invalid response. No retry is configured.
- Added immutable, startup-validated bank properties: HTTP(S) base URL, 2-second connect and
  5-second read defaults, and environment overrides. Invalid URLs, zero/sub-millisecond
  timeouts, and durations beyond the transport's integer-millisecond range fail startup.
- Selected the simple JDK request factory with output streaming enabled, retaining Boot's
  mapper/customizers and avoiding automatic streamed-POST authentication/redirect replays.
- Capped validated expiry years at 9999 during P2 review so a valid request fits the bank's
  four-digit year. Added tests for 9999, 10000, and the maximum representable `YearMonth` year.
- Added deterministic `MockRestServiceServer` tests for the exact contract, padded expiry,
  leading zeroes, long amounts, base paths, outcomes, invalid responses, failure reasons,
  single attempts, and sanitized errors. Added configuration-binding and timeout-boundary tests.
- Updated README configuration/testing instructions, the acceptance matrix, and
  [D10](decisions.md#d10---p2-transport-configuration-and-safe-technical-failures).

## P2 review fixes

- F1: malformed or overflowing `Content-Length` values now produce a sanitized
  `BankClientException(INVALID_RESPONSE)` instead of escaping as a `NumberFormatException`
  whose message can include raw header data.
- F2: conversion failures are checked for nested timeout causes before sanitization. A timeout
  during JSON reading or its final completeness check now produces `TIMEOUT`; malformed JSON
  remains `INVALID_RESPONSE`. Existing HTTP-status precedence is preserved.
- Added five deterministic regression cases: malformed, overflowing, and sensitive length
  headers, plus timeouts after partial and complete JSON. All five failed against the reviewed
  client before the fix. They now pass and verify safe messages, no retained causes, and
  exactly one attempt. No sleeps, live bank, or additional test dependency is needed.
- Moved the test stream into a static helper to avoid retaining the enclosing test instance.
  No new analysis exclusions or weaker checks were introduced. See
  [D11](decisions.md#d11---p2-response-reading-failures) for the reasoning.

## Existing P1 behavior retained

- Immutable `PostPaymentRequest`, required fields, ASCII PAN/CVV rules, GBP/USD/EUR,
  positive long amounts, strict scalar types, and future combined expiry with a UTC `Clock`.
- Shared Jackson mapper rejects extra JSON values/garbage and preserves trailing whitespace.
- Immutable safe `Payment` and `ConcurrentHashMap` repository. Only authorized/declined
  statuses and exactly four ASCII last digits are allowed in stored payment values.
- Existing `GET /payment/{id}` and its not-found behavior remain. The service's processing
  method is still a stub; it is deliberately not wired to the P2 client until P3.
- Embedded Tomcat core, EL, and WebSocket remain constrained to 10.1.63. The test-only
  loopback HTTP regression verifies valid, malformed, and oversized chunked-request trailers.
  See [D9](decisions.md#d9---fix-the-p1-review-findings) for the review fixes and their limits.

## Quality/security checks

- `check` and `build` include Checkstyle and SpotBugs with FindSecBugs for production and test
  code. Findings fail verification; versions remain pinned in `build.gradle`.
- Existing filters cover endpoint inventory, deliberate service/repository injection, and
  one exact loopback protocol-test method. P2 adds only a constructor-specific
  `EI_EXPOSE_REP2` filter for the intentionally shared configured `RestTemplate`.
- Fixed the other P2 findings in code: final bank client, ASCII HTTP(S) scheme matching, and
  test formatting. Reasons for narrow filters are recorded in
  [D8](decisions.md#d8---local-quality-and-security-gates).
- The application-scoped native Spring Boot BOM continues to isolate analysis dependencies.
  No new dependency, analysis service, token, or source-code upload was added for P2.
  These checks do not constitute a complete dependency CVE audit.

## Verification

- With JDK 17, `.\gradlew.bat build --no-daemon --continue` passed. The final run executed
  **242 tests across eight classes**, with zero failures, errors, or skips.
- P2 adds 103 cases to the 139-test baseline: bank client 75, configuration 25, and expiry-year
  boundaries 3. Existing retrieval, JSON, safe model, clock, and server regression tests pass.
- `checkstyleMain`, `checkstyleTest`, `spotbugsMain`, and `spotbugsTest` passed. XML reports
  contain zero unexcluded findings, zero analysis errors, and zero missing classes; both
  SpotBugs reports confirm FindSecBugs is enabled. Executable and plain JARs were produced.
- Documentation checks resolve all 29 local links/anchors across five Markdown files.
  Changed-file whitespace/EditorConfig and Java line-length checks pass, as does
  `git diff --check`. The pre-existing staged content is unchanged; HEAD remains the P1 merge
  `1155874`.
- `.editorconfig` and `imposters/` remain unchanged. No additional testing library was added.

Working PowerShell command:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat build --no-daemon --continue
```

Targeted bank tests:

```powershell
.\gradlew.bat test --tests '*AcquiringBankClientTest' --tests '*BankClientPropertiesTest'
```

Normal automated tests require no Docker or live bank. The supplied simulator was not started
for P2; the live smoke sequence remains P5. Before final submission, run `clean build` and
perform the documented simulator smoke checks if Docker is available.

## Local environment

The shell defaults to Java 8 through `JAVA_HOME`; the repository requires the installed
JDK 17 at `C:\Program Files\Java\jdk-17`. Set `JAVA_HOME` in the current PowerShell process
as above. README also supplies Git Bash syntax; do not use PowerShell assignment in Bash.

The ignored IntelliJ Gradle setting selects SDK `17`. Project SDK and Gradle JVM are separate;
reload Gradle after changing the latter. Previous unresolved plugin imports cleared after
**Sync All Gradle Projects**; the Checkstyle DTD was registered with **Alt+Enter > Fetch
external resource**. No IDE inspection was disabled. See the [README](../README.md) for setup.

## Next task

When P3 is requested, replace the `PaymentGatewayService.processPayment` stub with orchestration
through the P2 client. Add `POST /payment` with `@Valid`. Only after a definitive bank result,
create a gateway UUID, derive the last four digits, save one safe `Payment`, and return HTTP 201
with a `Location` header. Keep bank codes and full PAN/CVV out of stored/returned values.

Add application integration tests using a stubbed bank HTTP layer: POST then GET for both
bank outcomes, matching UUID and all seven safe fields, preserving `"0001"`, and proving GET
makes no bank request. The immutable payment model and thread-safe repository already exist.
HTTP rejection/error mapping and no-save failure coverage remain P4. No additional user input
blocks implementation; continue only within the next scope the user authorizes.

## Handoff format for subsequent sessions

Replace this snapshot instead of appending a transcript. Record branch and scope, completed
slices, exact verification commands/results, blockers, and the next concrete task. Keep
implementation state here and rationale in the decision log.