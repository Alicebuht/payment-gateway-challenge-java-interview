# Progress and continuation

Updated 2026-12-15 (Europe/Tallinn).

## Current state

The fork defaults to `dev`. PR #8 merged the P7 retry header at `1cf8614`. The
`P7/submission-review` branch starts from that merge. It corrects the generated
OpenAPI, adds two contract tests and shortens the reviewer and development docs.
Payment processing, validation and storage behavior are unchanged.

## Verification

The local shell defaults to Java 8. Use JDK 17 with the checked-in wrapper.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
.\gradlew.bat test --tests '*PaymentGatewayControllerTest' --offline --no-daemon
.\gradlew.bat clean build loadTest --offline --no-daemon
```

- Both new tests failed on the original specification. The focused run passed after
  the fix. The full build passed all 447 tests and the separate load test with no
  skips. Checkstyle and SpotBugs with FindSecBugs reported no findings.
- The [load test](decisions.md#d19---bank-concurrency-and-measured-local-capacity)
  peaked at eight bank calls. Under overload, 302 of 360 valid submissions received
  a busy response. All 800 lookups and all 90 valid recovery submissions succeeded.
- Ran `docker compose up -d bank_simulator` and the packaged JAR on a free loopback
  port. Both [README demos](../README.md#demo) passed, each with three bank calls.
  Authorized and declined records matched their GET responses. Bank 503, validation
  rejection, GET 400/404/406, Swagger UI and OpenAPI checks passed. Stopped the JAR
  and ran `docker compose down`.

## Next task

Before sharing the fork, verify that the default checkout includes the reviewed
OpenAPI changes. No functional requirement or test blocker remains.