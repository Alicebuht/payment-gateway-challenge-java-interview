# Payment gateway

Merchants use `POST /payment` to submit a card payment and `GET /payment/{id}` to
retrieve the bank's decision. The gateway validates each request before contacting
the supplied bank simulator.

## Build and run

Use JDK 17 and the Gradle wrapper. Run `./gradlew clean build` on macOS, Linux or
Git Bash, or `.\gradlew.bat clean build` in PowerShell. Tests use local stubs.
The build also runs Checkstyle and SpotBugs with FindSecBugs. Reports are in
`build/reports/`. Run the optional `loadTest` task separately to check overload and recovery.

For the demo, start Docker and run these commands from the project root.

```text
docker compose up -d bank_simulator
java -jar build/libs/payment-gateway-challenge-java-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1
```

Open [Swagger UI](http://localhost:8090/swagger-ui/index.html), select **POST /payment**
and use **Try it out** with this synthetic request. Choose a future expiry if needed.

```json
{
  "card_number": "0000000000000001",
  "expiry_month": 5,
  "expiry_year": 2030,
  "currency": "EUR",
  "amount": 5000,
  "cvv": "012"
}
```

| Change the card number | Expected result |
| --- | --- |
| Ends in an odd digit | 201 `Authorized` |
| Ends in 2, 4, 6 or 8 | 201 `Declined` |
| Ends in 0 | 503 from the bank, outcome unknown |
| Fewer than 14 digits | 400 `Rejected` before any bank call |

Both bank decisions create a payment. Follow the `Location` header or pass the returned
`id` to **GET /payment/{id}**. The response contains the same ID, status, last four digits,
expiry month and year, currency and amount. An unknown ID returns 404.

Stop the gateway with **Ctrl+C**, then run `docker compose down`.

## Design and assumptions

- **Validation.** All six fields are required. Card numbers (14–19 digits) and CVVs
  (3–4 digits) are strings to preserve leading zeroes. The month must be 1–12 and the year at most
  9999. The combined expiry must be after the current UTC month. The bank client
  sends it as `MM/YYYY`.
- **Money.** The gateway accepts `EUR`, `GBP` and `USD`. A positive `long` in minor units
  avoids rounding. The example requests €50.00.
- **Storage.** A thread-safe in-memory map stores only the seven response fields.
  Full card numbers and CVVs stay out of storage and logs. Lookups never call the bank.
  Each instance has its own records, which disappear on restart.
- **Capacity.** Each instance admits 32 concurrent payments by default. Excess requests
  fail immediately so a slow bank leaves threads available for lookups.
- **Retries.** The gateway never retries automatically. A busy gateway or a confirmed
  connection setup failure returns 503 with `retryable: true` and `Retry-After: 1`.
  A bank 503, timeout or lost response leaves the outcome uncertain. If
  `outcomeUnknown` is true, keep the `attemptId` and confirm the outcome with the
  bank before resubmitting.