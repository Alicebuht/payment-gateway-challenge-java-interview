# Working on this assessment

## Read first

This is the Java Checkout.com payment gateway take-home assessment. Use the latest user
request to determine scope. Read the [README](README.md) and inspect the relevant code
before editing. Keep the documented API, assumptions and demo consistent with the code.

## Workflow

- Check `git status --short --branch` before making changes and preserve existing user edits.
- Use phase-based branch names such as `P1/payment-gateway`, following the user's preference.
  If the current branch is `main`, create a phase branch before editing.
- Work in small, testable slices within the scope the user authorized.
- Review the diff after each slice. Keep commits coherent when committing is requested.
- Keep consequential design choices and assumptions concise in the README.
- Do not push or open a pull request against `cko-recruitment` repositories.

## Implementation constraints

- Extend the existing Java 17 / Spring Boot application. Prefer existing dependencies and
  simple constructor injection. Add a dependency only when it has a concrete purpose.
- Preserve `.editorconfig` and `imposters/`, as required by the starter README.
- Keep the API, bank wire format, and stored payment data distinct where their fields differ.
- Full card numbers and CVVs are transient inputs. Store and return only the last four digits
  with the required payment metadata. Never log request bodies, raw bank bodies, or sensitive
  values in errors or `toString()` output. Use synthetic cards in examples and tests.
- Validate before calling the bank. Distinguish bank declines from technical failures.
- Use an injectable `Clock` for expiry validation and fixed clocks in boundary tests.
- Keep normal automated tests independent of Docker and real bank network calls.
- Keep scope limited to the assessment. Database infrastructure, automatic retries,
  idempotency, merchant authentication, and deployment are outside the current plan.

## Verification

Use the checked-in Gradle wrapper with JDK 17. The installed system Gradle is not the baseline.

- Windows: `.\gradlew.bat check` runs tests, Checkstyle, and SpotBugs with FindSecBugs.
  For a targeted test while iterating, use:
  `.\gradlew.bat test --tests '*PaymentGatewayControllerTest'`.
- macOS/Linux: `./gradlew check`.
- Fix quality/security findings; do not disable failures or add broad suppression filters.
  See the README for reports and `config/spotbugs/exclude.xml` for justified exclusions.
- Before implementation is ready for submission: run `clean build` (including checks), then
  perform the documented simulator smoke checks if Docker is available.
- Documentation-only changes: inspect the diff and check links and consistency. Do not add
  tests that merely mirror documentation or implementation structure.

When reporting work, distinguish implemented behavior, verified behavior, and remaining work.