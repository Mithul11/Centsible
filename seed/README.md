# Synthetic data

Everything here is fabricated. The banks, people, merchants' UPI handles (`@okdemo`), account numbers
(`XXXXXXXX0001`) and references are invented. Never add real statements.

| Path | What it is |
|---|---|
| `statements/aster-demo-bank-sample.csv` | Sample statement for the fictional **Aster Demo Bank** (`aster-csv`): preamble, `dd/MM/yyyy`, separate Debit/Credit columns. |
| `statements/kestrel-sample-bank-sample.csv` | Sample statement for the fictional **Kestrel Sample Bank** (`kestrel-csv`): `dd-MMM-yyyy`, one Amount column plus `DR`/`CR`. |
| `demo/aster-demo-6-months.csv` | The demo dataset (Apr to Sep 2026) exported as an Aster statement. You can upload it through the import preview. |

The statement samples are byte-for-byte copies of `centsible-core/src/test/resources/statements/`. A test fails
if they drift apart.

## Demo data generator

`com.centsible.core.seed.DemoDataGenerator` produces six months for one demo user: salary, rent, one loan EMI,
subscriptions, everyday UPI spends and a few unusual purchases. It is deterministic (fixed seed `20260401`, end
month `2026-09`). A test pins its output, so any change to the generator is deliberate.

Regenerate the exported statement after changing the generator:

```bash
./mvnw -pl centsible-core -am -q compile
java -cp centsible-core/target/classes com.centsible.core.seed.DemoStatementWriter seed/demo/aster-demo-6-months.csv
```

## Demo profile

```bash
CENTSIBLE_DEMO_PASSWORD='pick-your-own-passphrase' \
  ./mvnw -pl centsible-app spring-boot:run -Dspring-boot.run.profiles=demo
```

This creates `demo@centsible.test` with your password and loads the generated data through the normal services.
Restarting is safe because every write uses a fixed idempotency key. The loader runs only with the `demo` profile
and `centsible.demo.enabled=true` (set only in `application-demo.yml`). It refuses to start without a password,
alongside a `prod` profile, or for an email outside `.test`.
