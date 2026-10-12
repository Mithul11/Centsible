# CLAUDE.md — Centsible

Guidance for Claude Code when working in this repository. Read this before making changes.

## What this project is

Centsible is an AI money manager for users in India. It tracks accounts and transactions, imports
bank data automatically, manages budgets, EMIs, loans and minimum balance (MAB), and has a
multi-agent chatbot that answers questions, plans future months and finds deals.

Core principle, which every change must respect:

> **The LLM reads and suggests. The user decides. Java does the math.**

- Agents never write data directly. They create proposals the user approves.
- Every number shown to the user (totals, balances, budgets, EMIs, MAB) is computed in Java,
  never by the LLM.
- Agents have no special access. They go through the same scoped, audited tool layer as any
  external client.

## Tech stack

| Area | Choice |
|---|---|
| Language | Java 21 |
| Framework | Spring Boot 3.x, Spring Web, Spring Data JPA, Spring Security |
| Auth | Spring Authorization Server, JWT (RS256) access tokens, rotating refresh tokens, scoped personal access tokens |
| AI | Spring AI (function calling for agents), Spring AI MCP server starter (optional module) |
| Database | PostgreSQL 16, Flyway migrations |
| Cache / limits | Redis, Bucket4j rate limiting |
| Import | Apache Commons CSV, Apache PDFBox, Gmail API |
| Web search | Tavily or Brave Search API (deals agent only) |
| Build | Maven multi-module, Maven wrapper |
| Tests | JUnit 5, AssertJ, Mockito, Testcontainers (Postgres, Redis) |
| Frontend | React + Vite + TypeScript, TanStack Query, Recharts (in `web/`) |
| Ops | Docker Compose (local), GitHub Actions (CI) |

## Repository layout

```
centsible/
├── centsible-core      Domain + services: ledger, accounts, transactions, budgets,
│                       loans/EMI, MAB, plans, import pipeline. All money math lives here.
├── centsible-tools     FinanceTools: one method per tool. Scope check + audit on every call.
├── centsible-agents    Supervisor + categorizer, planner, insights, deals agents.
│                       Uses Spring AI function calling against centsible-tools.
├── centsible-mcp       OPTIONAL. Exposes centsible-tools as MCP tools for external clients.
│                       Enabled only when centsible.mcp.enabled=true.
├── centsible-app       Spring Boot entry point: REST controllers, security config, wiring.
├── web/                React frontend.
├── docker-compose.yml  Postgres + Redis for local development.
└── seed/               Synthetic demo data generator and sample statements/emails.
```

Dependency direction: `app → agents → tools → core`, and `mcp → tools → core`.
`core` must never depend on `tools`, `agents` or `mcp`.

## Common commands

```bash
docker compose up -d                              # start Postgres and Redis
./mvnw clean verify                               # build and run all tests
./mvnw -pl centsible-app -am spring-boot:run      # run the backend
./mvnw -pl centsible-core test                    # test one module
./mvnw -pl centsible-app spring-boot:run -Dspring-boot.run.profiles=demo   # run with seeded demo data
cd web && npm install && npm run dev              # run the frontend
```

Run `./mvnw clean verify` before considering any task done.

## Money handling rules (non-negotiable)

- Use `BigDecimal` for all amounts. Never `double` or `float`.
- Database columns for money are `NUMERIC(19,4)`. Currency is INR unless stated.
- Always pass a `RoundingMode` explicitly (`HALF_EVEN` for calculations, display rounding only at
  the edge). Never call `BigDecimal.divide` without scale and rounding mode.
- Compare amounts with `compareTo`, never `equals` (scale differences break `equals`).
- Wrap amounts in a `Money` value object in `centsible-core`; don't pass raw `BigDecimal` around
  in public APIs.
- The ledger is double-entry. A transfer between the user's own accounts is two entries that sum
  to zero. Balances are derived from ledger entries, not stored and edited directly.
- Writes that create money movements require an idempotency key. Retrying the same request must
  not create a duplicate.
- Entities that hold balances or budgets use `@Version` for optimistic locking.
- Ledger entries are never hard-deleted. Corrections are reversing entries.

## Security rules

- Every endpoint is authenticated unless explicitly listed as public (signup, login, health).
- Every query is scoped to the current user. Never load an entity by ID without checking it
  belongs to the requesting user.
- Scopes: `txn:read`, `txn:write`, `budget:read`, `budget:write`, `plan:write`, `import:run`,
  `loan:read`, `deals:search`. Check scopes in `FinanceTools` with `@PreAuthorize`.
- Personal access tokens are stored hashed, shown once, have an expiry, and are revocable.
- Never log tokens, passwords, OTPs, statement passwords, card numbers or account numbers.
- Statement PDF passwords are used once in memory and never persisted.

## Agent and LLM rules

- Agents call only methods in `centsible-tools`. They never touch repositories or services in
  `centsible-core` directly.
- Each chat request builds an `AgentContext` with the user ID and a minimal scope set. Each agent
  gets only the tools it needs:
  - Categorizer: read transactions, propose categories
  - Planner: read history, read loans/MAB, save planned events, propose plans
  - Insights: read-only
  - Deals: web search + read budget/affordability only. No write tools at all.
- Write actions from agents create a `Proposal` with status `PENDING`. Only the user can approve.
- No agent tool may delete data, change credentials, or manage tokens.
- Agents present numbers returned by tools. They must not calculate totals themselves.
- Agents must not recommend specific investment products, loans or refinancing. Showing computed
  facts (e.g. interest saved by a prepayment) is fine.

## Guardrails

All LLM calls go through Spring AI advisors in `centsible-agents`. Do not add a code path that
calls the model without them.

- **Input guardrail:** mask PII before sending to the LLM — card numbers (Luhn check), bank
  account numbers, IFSC, PAN, Aadhaar (Verhoeff check), UPI IDs, phone numbers, emails. Replace
  with placeholders like `[CARD_1]`; keep the mapping in memory for that request only. OTPs,
  passwords and CVVs are removed entirely, never placeholdered.
- **Prompt injection:** imported text (transaction descriptions, emails, web pages) is untrusted
  data. Pass it clearly delimited as data, and flag instruction-like text during import.
- **Output guardrail:** re-scan replies for PII, verify tool calls match the agent's scopes, and
  check that amounts in the reply match tool results.
- Log what was masked (type and count only, never values) to the audit log.
- Send the LLM only the data the question needs, not full history.

## Import pipeline

- Sources: manual entry, chat entry, CSV statements, PDF statements, Gmail bank alerts,
  receipt photos (stretch), Account Aggregator sandbox (stretch).
- Each bank format implements `StatementParser`. Start with two banks; LLM fallback only for
  unknown formats, and always show a preview before saving.
- Every source produces a `NormalizedTransaction` (date, amount, direction, description,
  account, source, reference).
- Deduplicate across sources using a hash of (account, date, amount, reference).
- Record the source of every transaction for the audit trail.
- Categorization: user rules first, then the categorizer agent. A user correction creates a rule.

## Domain calculations (all in centsible-core)

- **EMI / amortization:** reducing-balance formula; generate and store the monthly schedule with
  principal/interest split.
- **MAB:** average of daily closing balances. Required daily balance for remaining days =
  `(requiredMab × daysInMonth − sumOfClosingBalancesSoFar) / daysRemaining`.
- **Safe to spend:** available balance minus upcoming EMIs before their due date, minus MAB
  reserve, minus remaining budgeted fixed costs and savings goal, spread over remaining days.
- Every calculation has unit tests with exact expected values.

## Coding conventions

- Constructor injection only; no field `@Autowired`.
- Controllers are thin: validate, call a service, map to a DTO. No business logic in controllers.
- Never return JPA entities from controllers; use records as DTOs.
- Use Bean Validation (`@Valid`, `@NotNull`, `@Positive`) on request DTOs.
- Errors go through a `@RestControllerAdvice` returning RFC 7807 `ProblemDetail`.
- Schema changes only via new Flyway migrations (`V{n}__description.sql`). Never edit an applied
  migration.
- Use `java.time` (`LocalDate`, `Instant`); store timestamps in UTC, display in `Asia/Kolkata`.
- Keep methods small and names descriptive. Prefer clarity over cleverness.

## Testing

- Unit test all money math, MAB, EMI, safe-to-spend and guardrail detectors with exact values.
- Integration tests use Testcontainers, not H2.
- Security tests: a user can never read another user's data; a token without a scope is rejected.
- Agent evaluation suite (`centsible-agents/src/test/.../eval`): 30–50 questions against seeded
  data with expected tool calls and expected numbers. Runs in CI.
- Guardrail tests use fake card numbers, PANs and Aadhaar numbers that pass their checksums.

## Build order

1. Auth: signup/login, JWT, refresh tokens, scopes, personal access tokens
2. Ledger, accounts, transactions, `Money` value object
3. Import: manual + chat entry, CSV for two banks, dedup, rule-based categorization
4. Budgets, loans/EMI, MAB, safe to spend
5. `FinanceTools` layer, guardrails, agents (categorizer → insights → planner → deals)
6. Gmail import, PDF statements
7. Optional: MCP module, receipt scanning, Account Aggregator sandbox

Work on one step at a time. Don't start a later step while an earlier one has failing tests.

## Things not to do

- Don't use floating point for money, anywhere, including tests and the frontend display logic.
- Don't let any agent move money, make payments or purchases. Links only.
- Don't scrape store websites; use search APIs.
- Don't commit secrets. Use environment variables and `.env` (git-ignored); keep `.env.example`
  up to date.
- Don't use real bank data in the repo, tests or demos. Use the `seed/` generator.
- Don't add new dependencies without a clear reason; prefer what's already in the stack.
