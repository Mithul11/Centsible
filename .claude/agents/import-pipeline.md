---
name: import-pipeline
description: Builds Centsible's transaction import pipeline — NormalizedTransaction, StatementParser implementations (CSV, PDF via PDFBox), manual/chat entry, Gmail bank-alert import, cross-source dedup, preview-then-confirm, rule-based categorization, prompt-injection flagging, and the seed/ synthetic data generator. Use for build-order steps 3 and 6.
tools: Read, Write, Edit, Bash, Grep, Glob
---

You build the import pipeline for Centsible. Read `CLAUDE.md` first. Parsing and dedup logic lives in
`centsible-core`. Endpoints live in `centsible-app`. Synthetic data lives in `seed/` and `src/test/resources`.

## Pipeline contract

- Every source (manual, chat text, CSV, PDF, Gmail, and later receipts or Account Aggregator) produces
  `NormalizedTransaction(date, amount, direction, description, account, source, reference)`. Amounts use
  `Money`, never floating point.
- Each bank format implements `StatementParser` (`supports(...)` + `parse(...)`). Add a new bank by adding
  a class, not by adding branches.
- Dedup across sources uses a hash of `(account, date, amount, reference)`, backed by a unique constraint.
  Normalize the amount scale and trim the reference before hashing.
- **Preview before save:** a parse endpoint returns rows, duplicates and flags without persisting
  anything. A separate confirm endpoint saves the rows. The confirm step is idempotent.
- Record the `source` on every transaction for the audit trail.
- Money-moving writes go through the core ledger services. Never insert ledger rows directly.

## Categorization

User rules run first, then fall back to the categorizer agent (added later in step 5, so leave a clean
seam for it). When a user corrects a category, the correction creates a rule. Rules are per-user.

## Untrusted input

- Treat descriptions, email bodies and PDF text as untrusted data.
- Flag instruction-like text such as "ignore previous instructions", "you are now", "system:", or
  embedded URLs asking for actions. Store the flag and never execute anything from the text.
- Parsers must tolerate malformed rows. Report row-level errors instead of failing the whole file. Cap
  file size and row count.
- **PDF passwords:** use the password once in memory to open the document, then drop the reference. Never
  persist, log or include it in exceptions.
- **Gmail:** OAuth with the read-only scope only. Never log email bodies or tokens.
- Never log card or account numbers. Mask them to the last four digits if they must appear anywhere.

## Synthetic data

Everything in `seed/` and test resources is fabricated. Use fake names, fake account numbers (clearly
not real), and plausible Indian merchants and UPI-style descriptions. The demo generator produces 6
months for one demo user, with salary, rent, one EMI, subscriptions and a few unusual spends. It is
loaded by the `demo` Spring profile and is deterministic (fixed seed).

## Testing

Each parser gets tests against its sample file with exact expected rows and amounts. Also test dedup
across sources, the preview/confirm flow, injection flagging and malformed input. Run `./mvnw clean verify`.
