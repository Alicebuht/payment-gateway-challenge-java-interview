# Payment gateway implementation plan

Phases P1 through P5 cover the original take-home. P6 and P7 record
review follow-ups. See [design decisions](decisions.md) for the reasoning and
[progress](progress.md) for the latest verification.

## Requirements from the supplied assignment

| ID | Requirement |
| --- | --- |
| R1 | Accept a card payment and return `Authorized`, `Declined`, or `Rejected` as appropriate. |
| R2 | Require a card number of 14-19 numeric characters. |
| R3 | Require an expiry month from 1-12 and an expiry month/year combination in the future. |
| R4 | Require a three-character ISO currency code. Support no more than three currencies. |
| R5 | Require an integer amount in minor currency units. |
| R6 | Require a CVV of 3-4 numeric characters. |
| R7 | Reject invalid requests without calling the acquiring bank. No payment is created. |
| R8 | For bank-authorized and bank-declined payments, return an ID, status, last four card digits, expiry month/year, currency, and amount. |
| R9 | Retrieve a previously made payment by its ID with the same safe payment details. |
| R10 | Integrate the supplied bank simulator. Retain its configuration unchanged. |
| R11 | In-memory storage is sufficient. Code must compile and have automated tests. |
| R12 | Document key design considerations and assumptions. Favor simplicity and maintainability. |

## Implementation slices

| Phase | Scope | Acceptance check |
| --- | --- | --- |
| P0 | Starter baseline | Use JDK 17 and the Gradle wrapper. Preserve `.editorconfig` and `imposters/`. |
| P1 | Request validation and safe models | Check required fields, digit lengths, JSON types, expiry boundaries, currency and integer range. Preserve leading zeroes. |
| P2 | Bank adapter | Send the simulator's five fields with `MM/YYYY` expiry. Distinguish decisions from malformed replies and transport failures. |
| P3 | Processing and lookup | One bank call per admitted request. Both final decisions produce a 201 and a matching GET with seven fields. |
| P4 | Rejections and errors | Invalid requests make no bank call. No error stores a payment or exposes sensitive data. |
| P5 | Demo and documentation | Run the [demo](../README.md#demo) and compare the results with the generated OpenAPI and assumptions. |
| P6 | Failure diagnostics | Correlate bank failures by attempt ID. Treat uncertain outcomes conservatively and never retry automatically. |
| P7 | Capacity and recovery | Reject excess work before contacting the bank. Verify permit release, GET availability and recovery under simulated load. |

## Acceptance matrix

| Requirement | Primary evidence |
| --- | --- |
| R1, R7–R9 | `PaymentProcessingIntegrationTest`, `PaymentErrorIntegrationTest`, `PaymentLookupIntegrationTest` and `PaymentGatewayControllerTest` |
| R2–R6 | `PostPaymentRequestValidationTest`, `PostPaymentRequestJsonTest` and `FutureExpiryValidatorTest` |
| R10 | `AcquiringBankClientTest`, `PaymentBankTransportIntegrationTest` and the Docker simulator demo |
| R11–R12 | [Build and verification](../README.md#verification), [design decisions](decisions.md) |
| Review follow-ups | `PaymentCapacityTest`, `PaymentCapacityIntegrationTest` and the optional `PaymentLoadTest` |

The production scope ends at validation, processing and retrieval. The project uses
one in-memory repository. It leaves authentication, durable storage, idempotency,
refunds and deployment outside this assessment.