# Payment gateway assessment

## For reviewers

A merchant sends `POST /payment` to authorize a card payment. The gateway validates the
request and calls the acquiring bank once if admitted. Both authorization and decline
create a record. Follow the `Location` header to retrieve it with `GET /payment/{id}`.

- **Invalid input** returns 400 `Rejected` before any bank call.
- **Card data** stays out of stored records except for the last four digits and expiry.
  The gateway never returns the full card number or CVV.
- **Technical failures** can leave the outcome unknown. Check `retryable` before
  resubmitting. The gateway never retries on its own.

[Build and run](#build-and-run) the [demo](#demo) or see [design decisions](docs/decisions.md) for the
validation assumptions, failure handling and limits of in-memory storage.

## Build and run

Use JDK 17 and the checked-in Gradle wrapper from the repository root. Tests use local
stubs. Only the demo requires Docker Compose v2. First runs download dependencies and
the bank simulator image.

**PowerShell** — adjust the installation path if needed.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
.\gradlew.bat clean build
```

**Bash** — select JDK 17 on macOS or Linux. In Git Bash on Windows, set
`export JAVA_HOME='/c/Program Files/Java/jdk-17'` first.

```bash
if [ -n "$JAVA_HOME" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi
./gradlew clean build
```

To run the demo, start Docker and run these commands in the same terminal.

```text
docker compose up -d bank_simulator
java -jar build/libs/payment-gateway-challenge-java-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1
```

The simulator uses ports 8080 and 2525. The gateway serves
[Swagger UI](http://localhost:8090/swagger-ui/index.html) and
[OpenAPI JSON](http://localhost:8090/v3/api-docs). If port 8090 is busy, append
`--server.port=8091` to the Java command and update the demo URL.

## Demo

Run one example in a second terminal. Both use synthetic cards expiring next January
and follow the returned `Location` for each created payment.

| Last digit or input | Expected POST result |
| --- | --- |
| 1, 3, 5, 7, 9 | 201 `Authorized` |
| 2, 4, 6, 8 | 201 `Declined` |
| 0 | Bank 503, outcome unknown |
| `invalid` | 400 `Rejected`, no payment ID |

### PowerShell

```powershell
$gateway = 'http://localhost:8090'
function New-DemoPayment([string]$CardNumber) {
  @{
    card_number = $CardNumber
    expiry_month = 1
    expiry_year = [DateTime]::UtcNow.Year + 1
    currency = 'GBP'
    amount = 100
    cvv = '012'
  } | ConvertTo-Json -Compress
}

foreach ($card in '0000000000000001', '0000000000000002') {
  $created = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$gateway/payment" `
    -ContentType 'application/json' -Body (New-DemoPayment $card)
  $created.StatusCode
  $created.Content
  Invoke-RestMethod -Uri "$gateway$($created.Headers.Location)" | ConvertTo-Json
}
foreach ($card in '0000000000000000', 'invalid') {
  New-DemoPayment $card |
    curl.exe -sS -i -H 'Content-Type: application/json' --data-binary '@-' "$gateway/payment"
}
```

### Bash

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

for card in '0000000000000001' '0000000000000002'; do
  response=$(post_payment "$card")
  printf '%s\n' "$response"
  location=$(printf '%s\n' "$response" |
    awk 'tolower($1)=="location:" {sub(/\r$/, "", $2); print $2; exit}')
  if [ -n "$location" ]; then
    curl -sS -i -w '\n' "$gateway$location"
  fi
done

post_payment '0000000000000000' # 503, outcome unknown
post_payment 'invalid'          # 400 Rejected
```

Press **Ctrl+C** in the gateway terminal and run `docker compose down` when finished.

## API contract

Send JSON with all six fields. Card numbers and CVVs are strings to preserve leading zeroes.

| Field | Accepted values |
| --- | --- |
| `card_number` | 14–19 ASCII digits |
| `expiry_month`, `expiry_year` | Integers, month 1–12, year up to 9999, strictly after the current UTC month |
| `currency` | `GBP`, `USD` or `EUR` |
| `amount` | Positive 64-bit integer in minor units, e.g. 1050 for GBP 10.50 |
| `cvv` | 3 or 4 ASCII digits |

POST 201 and GET 200 return the [same seven fields](docs/decisions.md#d2---gateway-http-and-json-contract).
GET uses the local repository and never calls the bank. An invalid ID returns 400,
an unknown UUID returns 404, and either route returns 406 for an incompatible `Accept`.

Invalid POSTs return `Rejected` with a message and optional field errors. Technical failures
return a diagnostic `attemptId`, `message`, `outcomeUnknown` and `retryable`.

| What happened | HTTP | Merchant action |
| --- | --- | --- |
| Busy gateway or confirmed connection setup failure | 503 | `retryable: true`. Wait at least one second (`Retry-After: 1`) before trying again. |
| Bank unavailable, lost or invalid response, local timeout | 503, 502, 504 respectively | `outcomeUnknown: true`. Confirm the outcome with the bank before resubmitting. |

A failed attempt has no stored payment. A 404 for its ID cannot tell you whether the
bank processed the request. See [retry guidance](docs/decisions.md#d18---unknown-outcomes-and-attempt-diagnostics).

## Configuration

| Environment variable | Default | Meaning |
| --- | --- | --- |
| `SERVER_PORT` | `8090` | Gateway port. Update the demo URL if changed. |
| `BANK_BASE_URL` | `http://localhost:8080` | The client appends `/payments` to this base URL. |
| `BANK_CONNECT_TIMEOUT` | `2s` | Finite connection timeout. |
| `BANK_READ_TIMEOUT` | `5s` | Finite response-read timeout. |
| `GATEWAY_MAX_CONCURRENT_PAYMENTS` | `32` | Maximum simultaneous payment attempts per instance. Must be positive. |

## Verification

`clean build` runs the tests, Checkstyle and SpotBugs with FindSecBugs. See
`build/reports/tests/test/`, `build/reports/checkstyle/` and `build/reports/spotbugs/`.
Run `check` with the wrapper to repeat the checks without packaging.

### Local load test

Run `./gradlew loadTest` or `.\gradlew.bat loadTest` to exercise a healthy bank,
overload and recovery. The test checks the concurrency limit, bank call count and
lookup availability. See `build/reports/loadTest/results.json` for counts and latency.
The clients, gateway and bank stub share one JVM. These results describe the
[local workload](docs/decisions.md#d19---bank-concurrency-and-measured-local-capacity).

## Assessment limits

Payments live in one process until restart. The map can grow without a fixed bound.
A production system would need merchant authentication, secure bank transport, shared
durable storage, idempotency and reconciliation for uncertain outcomes.