# Instructions for candidates

This is the Java version of the Payment Gateway challenge. If you haven't already read this [README.md](https://github.com/cko-recruitment/) on the details of this exercise, please do so now.

## Implementation planning

The take-home plan and AI continuation context are documented here:

- [Implementation plan](docs/implementation-plan.md): requirements, implementation slices, and tests.
- [Design decisions](docs/decisions.md): API contract, assumptions, and tradeoffs.
- [Progress and continuation](docs/progress.md): current state, verification, and the next task.
- [AI working instructions](AGENTS.md): context and workflow for future coding sessions.

## Requirements
- JDK 17
- Docker

## Quality and security checks

Run the checked-in wrapper with JDK 17:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat check --no-daemon
```

On macOS/Linux, use `./gradlew check`. The first run downloads the pinned analysis tools.
No analysis server, token, or running Docker service is needed.

For Git Bash on this Windows machine, select the JDK with Bash syntax:

```bash
export JAVA_HOME='/c/Program Files/Java/jdk-17'
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew check
```

For IntelliJ IDEA, set **Settings > Build, Execution, Deployment > Build Tools > Gradle >
Gradle JVM** to the installed JDK 17, then reload the Gradle project. The project SDK and
Gradle JVM are separate settings. An error saying the consumer needs Java 8 means Gradle
itself is still running on Java 8; `sourceCompatibility = '17'` does not select its JVM.

If IntelliJ reports unresolved plugin imports, run **Sync All Gradle Projects** from its
Gradle window or **Find Action** (`Ctrl+Shift+A`) after selecting JDK 17. If the Checkstyle
XML reports an unregistered DTD or undeclared `module`/`property` elements, put the caret
on its DTD URL and choose **Alt+Enter > Fetch external resource**. This registers the schema
for IDE validation; the Gradle Checkstyle task already resolves its bundled DTD.

`check` runs:

- All automated tests.
- Checkstyle on production and test Java: imports, braces, whitespace, indentation, and
  100-character lines, following the starter's formatting conventions.
- SpotBugs with FindSecBugs on production and test bytecode: bug and security patterns,
  including low-confidence findings. Any reported finding fails verification.

To run only analysis, use
`.\gradlew.bat checkstyleMain checkstyleTest spotbugsMain spotbugsTest`.
Inspect the HTML/XML reports under `build/reports/checkstyle/` and `build/reports/spotbugs/`;
the test report is `build/reports/tests/test/index.html`. `build` also runs these checks.

Checkstyle reports issues; use the IDE's existing `.editorconfig` settings to fix formatting.
Do not change `.editorconfig` or the bank simulator to satisfy a check. Review a potential
false positive before adding a narrowly scoped, explained exclusion.

These are source/bytecode checks; dependency CVE auditing and code review are separate.

Sensitive Spring MVC and Tomcat request diagnostics are held at INFO, including when
parent/root logging is DEBUG or TRACE. Retain these class-level guards when changing logging
settings; see [the logging decisions](docs/decisions.md#d15---p4-lookup-negotiation-and-request-logging).

The embedded Tomcat modules are constrained to 10.1.63 as a targeted security update to
the starter. A local HTTP regression test covers valid and malformed chunked-request trailers;
normal tests still need no bank simulator or Docker. The shared Jackson mapper also rejects
extra values or garbage after a JSON document. See [the review decisions](docs/decisions.md#d9---fix-the-p1-review-findings)
for the dependency choice and the limits of this verification.

## Payment API

| Route | Behavior |
| --- | --- |
| `POST /payment` | Validates the request, calls the bank once, stores an authorized or declined outcome, and returns HTTP 201 with `Location: /payment/{id}`. |
| `GET /payment/{id}` | Returns the stored safe payment details without calling the bank. |

POST and GET responses use `application/json`. Requests naming only incompatible response
media types receive HTTP 406 before ID conversion, repository lookup, bank calls, or payment
creation. Missing `Accept`, JSON, and wildcard requests are supported. With these supported
formats, malformed IDs return 400 and unknown IDs return 404 as described below.

The [request and response examples](docs/decisions.md#d2---gateway-http-and-json-contract)
define the JSON fields. Stored/returned payments contain a gateway UUID, status, last four
digits, expiry month/year, currency, and amount. Full card numbers, CVVs, and bank codes stay
out of storage and responses. Records are held in memory and disappear when the app restarts.

Invalid payment bodies return HTTP 400 with `status: Rejected` and no payment ID. Validation
errors include safe field details; `expiry` represents the combined expiry month/year rule:

```json
{
  "status": "Rejected",
  "message": "Payment request is invalid",
  "errors": [{"field": "card_number", "message": "must contain 14 to 19 digits"}]
}
```

Malformed JSON and wrong JSON types omit `errors`. Rejected values and parser diagnostics
are excluded from responses. Rejected requests do not reach the bank or create a record.

| Error | HTTP status | Safe message |
| --- | --- | --- |
| Unparseable or blank payment ID | 400 | `Payment ID is invalid` |
| Unknown payment ID | 404 | `Page not found` |
| Bank unavailable or connection failure | 503 | `Acquiring bank is unavailable` |
| Local bank connection/read timeout | 504 | `Acquiring bank request timed out` |
| Other bank status or invalid bank response | 502 | `Acquiring bank returned an invalid response` |

Lookup and technical errors contain only `message`. Technical failures are not declines;
they create no record and are not retried. See [the error decisions](docs/decisions.md#d14---p4-rejection-details-and-technical-http-failures).

## Bank client configuration

| Property | Environment override | Default |
| --- | --- | --- |
| `bank.base-url` | `BANK_BASE_URL` | `http://localhost:8080` |
| `bank.connect-timeout` | `BANK_CONNECT_TIMEOUT` | `2s` |
| `bank.read-timeout` | `BANK_READ_TIMEOUT` | `5s` |

The client appends `/payments` to the base URL, including any configured base path. Use an
HTTP(S) URL without credentials, query, or fragment. Timeouts accept duration units such as
`250ms` or `5s` and must be between 1ms and 2147483647ms; invalid settings fail startup.
The gateway remains on port 8090. Requests are not automatically retried.

Run the bank tests without Docker or a live simulator:

```powershell
.\gradlew.bat test --tests '*AcquiringBankClientTest' --tests '*BankClientPropertiesTest'
```

Select JDK 17 as described above. See [the transport decisions](docs/decisions.md#d10---p2-transport-configuration-and-safe-technical-failures)
for response validation, failure categories, and handling of sensitive data.

## Template structure

src/ - A skeleton SpringBoot Application

test/ - Some simple JUnit tests

imposters/ - contains the bank simulator configuration. Don't change this

.editorconfig - don't change this. It ensures a consistent set of rules for submissions when reformatting code

docker-compose.yml - configures the bank simulator


## API Documentation
For documentation openAPI is included, and it can be found under the following url: **http://localhost:8090/swagger-ui/index.html**

**Feel free to change the structure of the solution, use a different library etc.**