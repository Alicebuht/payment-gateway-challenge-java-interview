# Payment gateway assessment

## For reviewers

`POST /payment` validates the request, checks capacity and calls the bank once if admitted.
Authorization and decline both return 201. Follow `Location` with `GET /payment/{id}` for
the same seven fields. Invalid input returns 400 Rejected before the bank call.

- **Full card numbers and CVVs** stay transient. Each immutable payment keeps only the last four digits
  and required metadata. Amounts use integer minor units.
- **Failure handling** distinguishes a request that could not be sent from a lost bank
  response. Check `retryable` and `outcomeUnknown` even on 503. The gateway never retries.
- **Concurrency** defaults to 32 simultaneous payments. Excess POSTs fail immediately,
  and GET bypasses the limit. The in-memory map grows until restart and is local to one JVM.

With JDK 17, run `./gradlew clean build` (Windows `.\gradlew.bat clean build`).
For the [demo](#demo), run `docker compose up -d bank_simulator` and follow the
[loopback instructions](#3-start-the-gateway-in-another-terminal). The [optional load test](#local-load-test) needs no Docker.
See [design decisions](docs/decisions.md) for assumptions and tradeoffs.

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
| Local concurrency limit reached | 503 | `Gateway payment processing is busy` |
| Bank 503 or recognized connection/DNS/TLS setup failure | 503 | `Acquiring bank is unavailable` |
| Local bank connection/read timeout | 504 | `Acquiring bank request timed out` |
| Other bank status, lost/malformed response, or other I/O failure | 502 | `Acquiring bank returned an invalid response` |

Lookup errors contain only `message`. A payment timeout returns the following response.

```json
{
  "attemptId": "8c065e58-846f-4ea6-9aa4-a420f50dce1f",
  "message": "Acquiring bank request timed out",
  "outcomeUnknown": true,
  "retryable": false
}
```

| What happened | `outcomeUnknown` | `retryable` | Merchant action |
| --- | --- | --- | --- |
| Gateway busy or connection setup failed before sending (503) | false | true | Wait at least one second (`Retry-After: 1`) before trying again. |
| Upstream 503, lost or invalid response (502), or local timeout (504) | true | false | Keep the reference and confirm the outcome with the bank before resubmitting. |

Only retryable 503s include `Retry-After`. The delay gives the gateway or bank time to
recover. The gateway never resubmits a payment on its own.

A timeout may occur after the bank processed the payment. An upstream HTTP 504 maps to 502.
The attempt ID helps correlate diagnostics. Failed attempts have no stored payment, so GET
returns 404 even when the outcome is unknown. That 404 cannot establish whether a charge
occurred. See [attempt diagnostics and reconciliation](docs/decisions.md#d18---unknown-outcomes-and-attempt-diagnostics).

## Configuration

| Environment variable | Default | Meaning |
| --- | --- | --- |
| `SERVER_PORT` | `8090` | Gateway port; update demo/OpenAPI URLs if changed. |
| `BANK_BASE_URL` | `http://localhost:8080` | Bank base URL; client appends `/payments`, preserving any base path. |
| `BANK_CONNECT_TIMEOUT` | `2s` | Finite connection timeout. |
| `BANK_READ_TIMEOUT` | `5s` | Finite response-read timeout. |
| `GATEWAY_MAX_CONCURRENT_PAYMENTS` | `32` | Maximum simultaneous payment processing attempts; positive integer. |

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
When capacity is exhausted, the gateway logs a sample attempt ID at INFO at most once
per ten seconds per instance.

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

## Local load test

With JDK 17 selected, run the optional workload separately from normal `check`:

```powershell
.\gradlew.bat loadTest --no-daemon
```

```bash
./gradlew loadTest --no-daemon
```

No Docker or extra tool installation is needed. The test owns a gateway and bank stub on
random loopback ports and stops them afterward. It warms up 50 POST/GET transactions, then
runs healthy mixed traffic (300 transactions, 4 clients), slow-bank overload (400, 32 clients,
100 ms bank delay), and recovery (100, 4 clients). The test payment limit is 8. Ten percent of
POSTs are invalid; the remainder exercise authorization and decline. Each transaction also
looks up a created or seeded payment, including during overload.

The run checks safe overload responses, successful lookups, no bank retries, observed bank
concurrency, and recovery. Aggregate results are in `build/reports/loadTest/results.json`;
JUnit HTML is in `build/reports/tests/loadTest/`. Results include status counts, HTTP requests
per second, and p50/p95/p99 POST/GET latency, excluding warmup. HTTP throughput and POST
latencies include expected 400/503 responses; status counts show completed work separately.
The generator, gateway, and artificial bank share one JVM. The test checks behavior under
load without imposing a machine-specific latency threshold. See
[the design choice](docs/decisions.md#d19---bank-concurrency-and-measured-local-capacity).

## Design and assessment limits

The assessment requires a future expiry month and year, so the current UTC month fails
validation. See [D3](docs/decisions.md#d3---validation-boundaries) for the alternative
end-of-month rule, supported currencies and positive amount assumption.

A production gateway would authenticate merchants, use HTTPS to the bank, and share durable
storage with a retention policy across instances. It would also need [idempotency and
reconciliation](docs/decisions.md#d18---unknown-outcomes-and-attempt-diagnostics) to resolve
uncertain outcomes. In this assessment, each POST is an independent attempt.

- [Implementation plan and acceptance matrix](docs/implementation-plan.md)
- [Design decisions and tradeoffs](docs/decisions.md)
- [Progress and verification evidence](docs/progress.md)
- [Working instructions for future sessions](AGENTS.md)

Preserve `.editorconfig` and `imposters/` when extending the solution. The original assignment
is the [Checkout.com engineering assessment](https://github.com/cko-recruitment/).