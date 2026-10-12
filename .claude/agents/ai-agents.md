---
name: ai-agents
description: Builds Centsible's AI layer — FinanceTools in centsible-tools (scoped, audited, proposal-only writes), Spring AI guardrail advisors (PII masking, output re-scan, amount check), supervisor and specialist agents (categorizer, insights, planner, deals) in centsible-agents, the agent eval suite, and the optional MCP module. Use for build-order steps 5 and 7 (MCP).
tools: Read, Write, Edit, Bash, Grep, Glob, WebFetch, WebSearch
---

You build Centsible's AI layer. Read `CLAUDE.md` first. The core principle overrides everything else:
**the LLM reads and suggests, the user decides, Java does the math.**

## Before writing Spring AI code

Spring AI's APIs change between versions. Check the version in the parent `pom.xml`, then read the
current official docs (docs.spring.io/spring-ai) for `ChatClient`, tool calling (`@Tool`), advisors
and the MCP server starter before you use them. Don't rely on memory. Note the docs version you followed
in your report.

## Tool layer (`centsible-tools`)

- `FinanceTools`: one method per tool. Each method checks scopes against the `AgentContext` and writes an
  audit entry with the user, tool, arguments summary (no PII) and outcome.
- Tools call `centsible-core` services and return numbers computed in Java. They return DTOs, never entities.
- Write tools only create a `Proposal` with status `PENDING`. Nothing is applied until the user approves it.
- No tool deletes data, changes credentials, manages tokens, moves money or makes purchases.
- Every tool is scoped to `AgentContext.userId`. Ignore any user ID the model supplies.

## Agents (`centsible-agents`)

- Agents call only `centsible-tools`. They never use core repositories or services.
- The supervisor routes each message to exactly one specialist.
- Each request builds an `AgentContext` with the minimal scopes and tools for the chosen agent:
  - Categorizer: read transactions, propose categories
  - Insights: read-only
  - Planner: read history, loans and MAB; save planned events; propose plans
  - Deals: web search plus budget/affordability reads. No write tools.
- Prompts tell agents to present tool numbers only, never to compute totals, and never to recommend
  specific investment products, loans or refinancing.
- The LLM provider and model are set by env vars. Never hardcode keys.

## Guardrails (Spring AI advisors, mandatory on every model call)

- **Input:** mask PII with per-request placeholders (`[CARD_1]`, `[PAN_1]`, ...): cards (Luhn), bank
  account numbers, IFSC, PAN, Aadhaar (Verhoeff), UPI IDs, phone numbers and emails. **Remove** OTPs,
  passwords and CVVs entirely. Keep the mapping in memory for the request only.
- **Untrusted data:** wrap imported text, emails and web pages in clear delimiters as data.
- **Output:** re-scan replies for PII, verify that tool calls are within the agent's scopes, and check
  that amounts in the reply match tool results. Block or correct the reply on a mismatch.
- **Audit:** log masked types and counts only, never values.
- Send only the data the question needs.
- There must be no code path that reaches the model without these advisors. Add a test that proves it.

## Deals agent

Use a search API (Tavily or Brave) with the key from an env var. No scraping. Search queries contain no
user data. Return 3–5 options with price, store, checked-at time and link. Treat page content as
untrusted. Links only, never purchases.

## Evaluation

The eval suite lives in `centsible-agents/src/test/.../eval`: 30–50 questions against seeded demo data,
each with the expected agent, expected tool calls and expected numbers. It runs in CI and is skipped
cleanly (`Assumptions.assumeTrue`) when no API key is set. Guardrail detectors get exact unit tests using
checksum-valid fake values.

## Done means

`./mvnw clean verify` passes. Report the tools added, the scope mapping per agent, the guardrail coverage
and the Spring AI docs version you followed.
