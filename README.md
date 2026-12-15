# Payment gateway assessment

A Java 17 / Spring Boot 3.1.5 gateway that validates card payments, calls the supplied
acquiring-bank simulator once, and stores authorized or declined outcomes for retrieval.
Only the last four card digits and the required payment metadata are stored and returned.

## Requirements

- JDK 17. Use the checked-in Gradle 8.2.1 wrapper rather than a system Gradle installation.
- Docker with Docker Compose v2 for the bank simulator and live demo. Automated tests run
  without Docker or a live bank.
- PowerShell or Bash; the demo uses `curl.exe` on Windows and `curl` on macOS/Linux/Git Bash.
- Network access for the first Gradle dependency download and Docker image pull.

Run commands from the repository root. The examples below use synthetic cards only.

## Build and run

### 1. Select JDK 17 and build

PowerShell, adjusting the JDK path for your installation:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
java -version
.\gradlew.bat --version
.\gradlew.bat clean build --no-daemon
```

Git Bash on this Windows machine:

```bash
export JAVA_HOME='/c/Program Files/Java/jdk-17'
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew --version
./gradlew clean build --no-daemon
```

On macOS/Linux, select your installed JDK 17 and run the same `./gradlew` commands.
The wrapper's `--version` output must report JVM 17. Build runs tests, Checkstyle, and
SpotBugs with FindSecBugs, and produces executable and plain JARs under `build/libs/`.

### 2. Start the bank simulator

Start Docker Desktop/the Docker daemon, then run in either shell:

```text
docker compose up -d bank_simulator
docker compose ps bank_simulator
```

The first run pulls `bbyars/mountebank:2.8.1`. The checked-in `docker-compose.yml` and
`imposters/` configure the simulator; no gateway-side card-ending rules are used.

| Service | Default port | Purpose |
| --- | --- | --- |
| Gateway | 8090 | `POST /payment`, `GET /payment/{id}`, OpenAPI |
| Bank simulator | 8080 | Bank `POST /payments` |
| Simulator administration | 2525 | Mountebank administration; not the gateway API |

### 3. Start the gateway in another terminal

Select JDK 17 in this terminal too. Choose one startup method and leave it running.

PowerShell:

```powershell
.\gradlew.bat bootRun --no-daemon --args='--server.address=127.0.0.1'
```

Bash:

```bash
./gradlew bootRun --no-daemon --args='--server.address=127.0.0.1'
```

Or run the executable JAR produced by the build, in either shell:

```text
java -jar build/libs/payment-gateway-challenge-java-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1
```

The examples bind the gateway to loopback. If 8090 is occupied, append `--server.port=8091`
to the JAR command, or include it inside the wrapper's `--args` string. Change the demo's
`gateway` variable to match. Do not start both startup methods on the same port.

Open [Swagger UI](http://localhost:8090/swagger-ui/index.html) or
[OpenAPI JSON](http://localhost:8090/v3/api-docs) after startup. Change the port if overridden.

## Demo

Use one shell's complete example below in a third terminal while both services are running.
Both examples generate January of next year in UTC, so the expiry remains in the future.
The simulator selects outcomes from the final card digit:

| Synthetic card/input | Expected POST result |
| --- | --- |
| `0000000000000001` (or any odd final digit) | 201, `Authorized`, ID and safe metadata |
| `0000000000000002` (also endings 4/6/8) | 201, `Declined`, ID and safe metadata |
| `0000000000000000` | 503, `Acquiring bank is unavailable`, unknown outcome with a diagnostic `attemptId` |
| `invalid` | 400, `Rejected`, safe validation details, no bank call or ID |

### PowerShell

`Invoke-WebRequest` captures successful response headers for retrieval. The error examples
use `curl.exe` to show status and body without PowerShell treating expected HTTP errors as
exceptions. Piping JSON into curl preserves its quotes across Windows PowerShell and PowerShell 7.

```powershell
$gateway = 'http://localhost:8090'
$expiryYear = [DateTime]::UtcNow.Year + 1
$headers = @{ Accept = 'application/json' }

function New-DemoPayment([string]$CardNumber) {
  @{
    card_number = $CardNumber
    expiry_month = 1
    expiry_year = $expiryYear
    currency = 'GBP'
    amount = 100
    cvv = '012'
  } | ConvertTo-Json -Compress
}

# Authorized: 201, Location, and the same seven safe fields on GET.
$authorized = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$gateway/payment" `
  -Headers $headers -ContentType 'application/json' `
  -Body (New-DemoPayment '0000000000000001')
$authorized.StatusCode
$authorized.Headers.Location
$authorized.Content
Invoke-RestMethod -Uri "$gateway$($authorized.Headers.Location)" -Headers $headers |
  ConvertTo-Json

# Declined: also 201, with its own retrievable ID.
$declined = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$gateway/payment" `
  -Headers $headers -ContentType 'application/json' `
  -Body (New-DemoPayment '0000000000000002')
$declined.StatusCode
$declined.Content
Invoke-RestMethod -Uri "$gateway$($declined.Headers.Location)" -Headers $headers |
  ConvertTo-Json

# Bank failure (503, inspect attemptId/outcomeUnknown/retryable), then 400 Rejected.
foreach ($cardNumber in '0000000000000000', 'invalid') {
  New-DemoPayment $cardNumber |
    curl.exe -sS -i -H 'Content-Type: application/json' -H 'Accept: application/json' `
      --data-binary '@-' "$gateway/payment"
}

# Malformed ID: 400. Unknown valid UUID: 404.
curl.exe -sS -i -H 'Accept: application/json' "$gateway/payment/not-a-uuid"
curl.exe -sS -i -H 'Accept: application/json' `
  "$gateway/payment/00000000-0000-0000-0000-000000000000"

# Unsupported response format: 406 before ID conversion or a bank call.
curl.exe -sS -i -H 'Accept: application/xml' "$gateway/payment/not-a-uuid"
New-DemoPayment '0000000000000001' |
  curl.exe -sS -i -H 'Content-Type: application/json' -H 'Accept: application/xml' `
    --data-binary '@-' "$gateway/payment"
```

### Bash (macOS, Linux, or Git Bash)

The GET follows the relative `Location` from each successful POST; no JSON parser is required.

```bash
gateway='http://localhost:8090'
expiry_year=$(( $(date -u +%Y) + 1 ))

post_payment() {
  curl -sS -i -w '\n' -H 'Content-Type: application/json' -H 'Accept: application/json' \
    --data-binary @- "$gateway/payment" <<JSON
{"card_number":"$1","expiry_month":1,"expiry_year":$expiry_year,
 "currency":"GBP","amount":100,"cvv":"012"}
JSON
}

# Authorized and declined: each POST returns 201, each GET returns identical safe metadata.
for card in '0000000000000001' '0000000000000002'; do
  response=$(post_payment "$card")
  printf '%s\n' "$response"
  location=$(printf '%s\n' "$response" |
    awk 'tolower($1)=="location:" {sub(/\r$/, "", $2); print $2; exit}')
  curl -sS -i -w '\n' -H 'Accept: application/json' "$gateway$location"
done

post_payment '0000000000000000' # 503: unknown outcome; do not retry automatically
post_payment 'invalid'          # 400: Rejected
curl -sS -i -w '\n' -H 'Accept: application/json' "$gateway/payment/not-a-uuid" # 400
curl -sS -i -w '\n' -H 'Accept: application/json' \
  "$gateway/payment/00000000-0000-0000-0000-000000000000" # 404
curl -sS -i -w '\n' -H 'Accept: application/xml' "$gateway/payment/not-a-uuid" # 406
```

Stop the gateway with **Ctrl+C** in its terminal. Stop/remove this Compose project's simulator
and network when finished:

```text
docker compose down
```

## API contract

| Route | Behavior |
| --- | --- |
| `POST /payment` | Validates, calls the bank once, stores a definite outcome, returns 201 with relative `Location`. |
| `GET /payment/{id}` | Returns the same stored payment with 200; no bank call. |

Both routes produce `application/json`. Missing `Accept`, JSON, and wildcard requests are
supported. Incompatible response formats return 406 before validation, ID conversion,
repository access, or bank calls. The body schemas below describe supported JSON responses;
406 does not promise a JSON error body.

All six input fields are required: `card_number`, `expiry_month`, `expiry_year`, `currency`,
`amount`, and `cvv`.
PAN and CVV must be strings of 14-19 and 3-4 ASCII digits respectively. Expiry month is 1-12,
year is at most 9999, and the combined expiry must be strictly after the current UTC month.
Currencies are exactly `GBP`, `USD`, and `EUR`. Amount is a positive integer in minor units,
from 1 through Java's `Long.MAX_VALUE`. Expiry and amount must use integer JSON tokens; numeric
strings, fractions, and overflow are rejected for those fields. Extra JSON documents are also
rejected. Leading zeroes are preserved; no Luhn or card-brand rule is added.

Authorized and declined responses contain exactly `id`, `status`, `cardNumberLastFour`,
`expiryMonth`, `expiryYear`, `currency`, and `amount`. CVV, full PAN, and bank authorization
codes are absent. See [the JSON examples](docs/decisions.md#d2---gateway-http-and-json-contract).

Invalid POST bodies return 400 with `status: Rejected` and no ID. Validation failures expose
only controlled messages and API field names; `expiry` represents the combined expiry rule:

```json
{
  "status": "Rejected",
  "message": "Payment request is invalid",
  "errors": [{"field": "card_number", "message": "must contain 14 to 19 digits"}]
}
```

Malformed JSON and wrong types use the same status/message and omit `errors`. Rejected
requests do not reach the bank or create a record.

| Error | HTTP status | Message |
| --- | --- | --- |
| Unparseable/blank payment ID | 400 | `Payment ID is invalid` |
| Unknown payment UUID | 404 | `Page not found` |
| Bank 503 or recognized connection/DNS/TLS setup failure | 503 | `Acquiring bank is unavailable` |
| Local bank connection/read timeout | 504 | `Acquiring bank request timed out` |
| Other bank status, lost/malformed response, or other I/O failure | 502 | `Acquiring bank returned an invalid response` |

Lookup errors contain only `message`. Bank failures include a diagnostic reference and explicit
uncertainty/retry guidance, for example:

```json
{
  "attemptId": "8c065e58-846f-4ea6-9aa4-a420f50dce1f",
  "message": "Acquiring bank request timed out",
  "outcomeUnknown": true,
  "retryable": false
}
```

These flags apply to all bank technical failures, including 503. They do not establish whether
the bank charged the card. Do not retry automatically; retain the reference and investigate
the bank outcome before another attempt. The reference correlates with one gateway WARN
containing its reason and elapsed milliseconds. It is not a bank transaction ID, idempotency
key, or stored payment; GET of a failed attempt reference returns 404.

An upstream HTTP 504 maps to 502; gateway 504 identifies a local transport timeout. A dropped
response after request receipt maps to 502. Technical failures create no payment record and
the gateway makes no automatic retry. See [the error contract](docs/decisions.md#d6---errors-and-rejection-semantics)
and [attempt diagnostics](docs/decisions.md#d18---unknown-outcomes-and-attempt-diagnostics).

## Configuration

| Environment variable | Default | Meaning |
| --- | --- | --- |
| `SERVER_PORT` | `8090` | Gateway port; update demo/OpenAPI URLs if changed. |
| `BANK_BASE_URL` | `http://localhost:8080` | Bank base URL; client appends `/payments`, preserving any base path. |
| `BANK_CONNECT_TIMEOUT` | `2s` | Finite connection timeout. |
| `BANK_READ_TIMEOUT` | `5s` | Finite response-read timeout. |

Bank URLs must be HTTP(S), without credentials, query, or fragment. Timeouts accept units such
as `250ms` and must be between 1ms and 2147483647ms; invalid configuration fails startup.
Set overrides before starting the gateway. PowerShell uses `$env:BANK_READ_TIMEOUT = '3s'`;
Bash uses `export BANK_READ_TIMEOUT='3s'`. See [the transport decisions](docs/decisions.md#d10---bank-transport-configuration-and-safe-technical-failures).

## Tests, quality, and security

PowerShell: `.\gradlew.bat check --no-daemon`. Bash: `./gradlew check --no-daemon`.
Normal tests use fixed clocks and stubbed bank HTTP. Server and real-transport regressions
use owned loopback servers on random ports; tests require no Docker or external bank calls.

`clean build` includes all tests, Checkstyle on production/test Java, and SpotBugs with
FindSecBugs on production/test bytecode. Findings fail the build. Reports are under
`build/reports/tests/test/`, `build/reports/checkstyle/`, and `build/reports/spotbugs/`.
Targeted bank tests: `test --tests '*AcquiringBankClientTest' --tests '*BankClientPropertiesTest'`.
Targeted API tests: `test --tests '*Payment*IntegrationTest'` (use the wrapper and JDK 17).

Request and bank DTO string output is redacted. Rejected values, raw bank bodies, and upstream
exception causes are excluded from gateway responses and diagnostics. Sensitive Spring MVC,
Tomcat, and JDK bank-transport loggers stay at INFO when parent/root logging is DEBUG/TRACE;
retain these exact class-level guards. See [D15](docs/decisions.md#d15---lookup-negotiation-and-request-logging)
and [D17](docs/decisions.md#d17---jdk-bank-transport-logging-guard).

Each bank technical failure emits one WARN with a gateway-generated attempt UUID, controlled
reason identifier, and elapsed milliseconds. Request fields and exception objects are excluded;
normal declines and validation rejections do not generate this bank-failure warning.

Checkstyle preserves the starter formatting rules. SpotBugs exclusions are narrow and
explained in [D8](docs/decisions.md#d8---local-quality-and-security-gates). Embedded Tomcat
modules are aligned at 10.1.63 with a protocol regression; see
[D9](docs/decisions.md#d9---embedded-server-and-json-document-hardening). These checks do not constitute a complete
dependency CVE audit or production security assessment.

For IntelliJ, choose JDK 17 under **Settings > Build, Execution, Deployment > Build Tools >
Gradle > Gradle JVM**, then **Sync All Gradle Projects**. Project SDK and Gradle JVM are separate.
A build requesting Java 8 usually means the wrapper/IDE still runs on Java 8. PowerShell
`$env:JAVA_HOME` syntax does not work in Bash; use the setup for your shell above. For Checkstyle
DTD inspection errors, use **Alt+Enter > Fetch external resource** on the DTD URL.

If IntelliJ reports `@ExceptionHandler` methods as unused, register
`org.springframework.web.bind.annotation.ExceptionHandler` under **Settings > Editor >
Inspections > Java > Declaration redundancy > Unused declaration > Entry points > Annotations**.
Spring invokes these methods reflectively; the HTTP integration tests exercise them. See
[JetBrains' annotation entry-point guidance](https://support.jetbrains.com/hc/en-us/articles/40249849079570-IntelliJ-code-analysis-unable-to-recognise-methods-annotated-by-3rd-party-annotations).

## Design and assessment limits

Validation runs before the bank. The service stores an immutable payment only after a valid
authorization or decline; bank wire DTOs and API/stored data remain distinct. `ConcurrentHashMap`
provides thread-safe local storage. Amounts remain integral minor units without floating-point
conversion. The three currencies, positive amount, and rejection of the current expiry month
are documented assumptions in [D3](docs/decisions.md#d3---validation-boundaries).

Records disappear on restart and are local to one process. A bank may charge a card before a
response is lost or the gateway stops; a technical error does not establish that no charge
occurred. Repeating a POST creates an independent attempt. Automatic retries, idempotency,
durable reconciliation, database infrastructure, merchant authentication, and deployment
are outside this assessment's scope.

Before submission, check that the repository's default branch or the branch explicitly shared
with the recruiter contains the final reviewed work. Verify startup and examples from that
checkout. Follow the recruiter's delivery instructions; preserve the completed branch until
the final changes have been reviewed and merged.

- [Implementation plan and acceptance matrix](docs/implementation-plan.md)
- [Design decisions and tradeoffs](docs/decisions.md)
- [Progress and verification evidence](docs/progress.md)
- [Working instructions for future sessions](AGENTS.md)

Preserve `.editorconfig` and `imposters/` when extending the solution. The original assignment
is the [Checkout.com engineering assessment](https://github.com/cko-recruitment/).