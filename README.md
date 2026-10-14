# Centsible

Centsible is an AI money manager for users in India. It tracks your accounts and transactions, imports bank
data from CSV and PDF statements and Gmail bank alerts, and manages budgets, savings goals, EMIs, loans and
minimum average balance (MAB). A multi-agent chat answers questions, helps plan future months and finds deals.

## The safety model

> **The LLM reads and suggests. The user decides. Java does the math.**

- **Agents never write data.** Every agent write (a planned event, a monthly plan, category corrections) becomes
  a `PENDING` proposal. Only a signed-in user can approve it. A personal access token, and so any agent or MCP
  client, can create proposals but never approve them.
- **Every number is computed in Java.** Balances, budgets, EMIs, MAB and safe-to-spend are calculated in
  `centsible-core` with `BigDecimal` and explicit rounding. Agents only present numbers returned by tools. An
  output guardrail checks that every amount in a reply matches a tool result, and a reply that fails the check is
  replaced with a fixed notice before anything is streamed.
- **Agents have no special access.** They call the same scoped, audited tool layer an external MCP client uses.
  Each agent gets only its own tools, and its scopes are its own scopes intersected with the caller's token.
- **Guardrails on every model call.** Card numbers (Luhn), Aadhaar (Verhoeff), PAN, IFSC, account numbers, UPI
  IDs, phone numbers and emails are masked before text reaches the model. OTPs, passwords and CVVs are removed.
  Imported text, emails and web pages are passed as clearly delimited untrusted data. A build-time test fails if
  any code reaches a model without going through the guarded client.
- **Money rules.** There is no floating point anywhere, frontend included. The ledger is double-entry with
  balances derived from entries. Corrections are reversing entries and nothing is hard-deleted. Every
  money-moving write takes an idempotency key.

## Architecture

```mermaid
flowchart LR
    web["web/ (React + Vite)"] -->|REST + SSE| app
    claude["MCP client<br/>(e.g. Claude Desktop)"] -->|"streamable HTTP, PAT"| mcp

    subgraph backend["Spring Boot backend"]
        app["centsible-app<br/>controllers, security, chat SSE"]
        mcp["centsible-mcp<br/>(optional)"]
        agents["centsible-agents<br/>supervisor + categorizer, insights,<br/>planner, deals + guardrails"]
        tools["centsible-tools<br/>FinanceTools, DealsTools<br/>scope check + audit"]
        core["centsible-core<br/>ledger, import, budgets, EMI, MAB,<br/>safe to spend, proposals"]
        app --> agents --> tools --> core
        mcp --> tools
        app --> core
    end

    agents -->|guarded calls only| llm["LLM provider<br/>(Anthropic / OpenAI)"]
    core --> pg[(PostgreSQL 16)]
    app --> redis[(Redis<br/>rate limits)]
    app -.->|read-only OAuth| gmail["Gmail API"]
    app -.->|search API only| search["Tavily / Brave"]
```

`core` never depends on `tools`, `agents` or `mcp`. Agents call only `centsible-tools`.

| Module | What it holds |
|---|---|
| `centsible-core` | Domain and services: `Money`, double-entry ledger, accounts, transactions, import pipeline (CSV, PDF, email alerts), dedup, categorization rules, budgets, goals, loans/EMI, MAB, safe to spend, plans, proposals. All money math. Flyway migrations. |
| `centsible-tools` | `FinanceTools` and `DealsTools`: one method per tool, each with a scope check against the `AgentContext`, one audit row and bounded arguments. Write tools only create proposals. |
| `centsible-agents` | The guarded chat client and advisors (PII masking, tool-scope check, amount verification), the supervisor, the specialist agents and the eval suite. |
| `centsible-mcp` | Optional MCP server exposing the tools to external clients. Off unless `centsible.mcp.enabled=true`. |
| `centsible-app` | Spring Boot entry point: REST controllers, auth (JWT, refresh tokens, personal access tokens), rate limiting, streaming chat, Gmail and deals wiring. |
| `web/` | React + TypeScript frontend. |
| `seed/` | Synthetic demo data generator output and sample statements and emails. No real bank data. |

## Tech stack

Java 21, Spring Boot 3.5, Spring Security (RS256 JWT, rotating refresh tokens, scoped personal access tokens),
Spring Data JPA, PostgreSQL 16 with Flyway, Redis with Bucket4j, Spring AI 1.1 (tool calling, advisors, MCP
server), Apache Commons CSV, Apache PDFBox, Gmail REST API, Tavily or Brave Search API, JUnit 5, AssertJ,
Mockito, Testcontainers. Frontend: React, Vite, TypeScript, TanStack Query, Recharts. Maven multi-module build,
Docker Compose, GitHub Actions.

## Run it locally with the demo profile

You need Java 21, Docker Desktop and Node.js 20 or later.

```bash
# 1. Start PostgreSQL and Redis
docker compose up -d

# 2. Copy the environment template and choose a demo password (at least 12 characters)
cp .env.example .env            # then edit .env: set CENTSIBLE_DEMO_PASSWORD

# 3. Run the backend with the demo profile (loads 6 months of synthetic data for demo@centsible.test)
export CENTSIBLE_DEMO_PASSWORD='choose-a-long-password'
./mvnw -pl centsible-app -am spring-boot:run -Dspring-boot.run.profiles=demo

# 4. Run the frontend (another terminal)
cd web && npm install && npm run dev
```

Open http://localhost:5173 and sign in as `demo@centsible.test` with the password you chose. The demo profile
uses a throwaway signing key, refuses to run alongside a `prod` profile, and never loads outside the demo
profile. For a clean local run without demo data, use `-Dspring-boot.run.profiles=local`.

Optional features stay off until you configure them in `.env`:

| Feature | Variables |
|---|---|
| Chat agents | `CENTSIBLE_LLM_PROVIDER=anthropic` or `openai`, plus `ANTHROPIC_API_KEY` or `OPENAI_API_KEY`. Without them, chat answers 503 and everything else works. |
| Deals search | `CENTSIBLE_SEARCH_PROVIDER=tavily` or `brave`, plus `TAVILY_API_KEY` or `BRAVE_SEARCH_API_KEY`. `CENTSIBLE_DEALS_WATCH_ENABLED=true` turns on the daily watchlist check. |
| Gmail import | `CENTSIBLE_GMAIL_ENABLED=true`, `GMAIL_CLIENT_ID`, `GMAIL_CLIENT_SECRET`, `GMAIL_REDIRECT_URI`, `GMAIL_TOKEN_ENCRYPTION_KEY` (read-only scope only). |
| MCP server | `CENTSIBLE_MCP_ENABLED=true`; see [Connect Claude Desktop](#connect-claude-desktop-mcp). |

### Build and test

```bash
./mvnw clean verify          # all modules; integration tests need Docker (they are skipped without it)
cd web && npm run build && npm run lint && npm test
```

The agent evaluation suite (`centsible-agents/src/test/.../eval`) has 37 questions against the seeded demo
data. Its deterministic layer runs in CI without an API key. Its live layer runs when `CENTSIBLE_LLM_PROVIDER`
and the matching key are set.

## Demo walkthrough

1. **Sign in and look at Home.** Signed in as the demo user, Home shows today's safe-to-spend amount and how it
   was worked out (balance, EMIs due, MAB reserve, fixed costs, goal savings), plus budget alerts at 80% and
   100%, EMI status and detected recurring expenses such as rent and subscriptions.
2. **Import a statement.** On **Import**, upload `seed/statements/aster-demo-bank-sample.csv` (or a sample PDF from
   `seed/statements/`). The preview flags duplicates and any instruction-like text and saves nothing. Untick a
   row, confirm, and only the selected rows are posted. Confirming twice never posts twice.
3. **Add a spend in plain words.** Use quick entry: type `spent 60 on auto`, check the preview, and confirm.
4. **Fix a category.** Open **Categories**, correct a transaction's category and leave "create a rule" ticked.
   The next matching transaction is categorised automatically.
5. **Check loans and MAB.** Open **Loans & EMIs** to see the stored schedule with paid and missed instalments, and
   run a prepayment what-if (interest and months saved, shown as computed facts only). Open **Minimum
   balance** to see the daily balances chart and the balance needed on each remaining day.
6. **Ask the agents.** With a provider configured, open **Chat** and ask "How much did I spend on food last
   month?" (insights) and "Plan next month with a 5,000 saving" (planner). Progress events show which agent and
   which tools were used. The planner's answer is a proposal, not a change.
7. **Decide.** Open **Proposals** and approve or reject what the agent proposed. An approved monthly plan is
   created as a draft, and you approve that separately under **Plan review**. Nothing an agent suggests takes
   effect until you approve it.

## Connect Claude Desktop (MCP)

Centsible can expose its finance tools (balances, transactions, budgets, EMIs, MAB, plans) as an
[MCP](https://modelcontextprotocol.io) server, so an MCP client such as Claude Desktop can answer questions about
your money. The server is optional and **off by default**.

### 1. Enable the server

Set the environment variable before starting the backend (see `.env.example`):

```bash
CENTSIBLE_MCP_ENABLED=true
```

This turns on `centsible.mcp.enabled`. The endpoint is then served over MCP streamable HTTP at
`http://localhost:8080/mcp`. When the flag is off, there is no `/mcp` endpoint and no MCP beans are created,
whatever `spring.ai.mcp.server.*` says.

### 2. Create a personal access token

In the web app, open **Settings → Tokens** (`/settings/tokens`) and create a token. Grant only the scopes the
client needs, for example `txn:read budget:read loan:read` for read-only questions. Add `plan:write` or
`txn:write` only if you want the client to *propose* plans, planned events or category changes. The token
(`cts_pat_...`) is shown once. Copy it into an environment variable and never paste it into a config file:

```bash
export CENTSIBLE_PAT=cts_pat_...
```

How `/mcp` handles authentication and access:

- `/mcp` accepts **personal access tokens only**. A request without a token gets `401`. A session JWT from the web
  app gets `403`.
- Each tool call runs for the token's user with exactly the token's scopes, under the agent name `mcp`. The
  scope checks and audit entries are the same as for the in-app agents. A tool whose scope the token lacks
  returns an error and is audited as `DENIED`. The user never comes from tool arguments.
- Write tools only create **PENDING proposals**. You approve or reject them in the app, and approving needs a
  signed-in session, never a PAT. No tool deletes data, moves money or manages tokens.
- Tool calls are limited to 60 per minute per user (`centsible.mcp.rate-limit.*`). The limiter fails closed:
  if Redis is unavailable, calls are rejected.
- You can revoke the token at any time in **Settings → Tokens**.

### 3. Configure Claude Desktop

Claude Desktop starts local (stdio) MCP servers, so use the `mcp-remote` bridge to reach the HTTP endpoint.
Edit `claude_desktop_config.json` (Settings → Developer → Edit Config):

```json
{
  "mcpServers": {
    "centsible": {
      "command": "npx",
      "args": [
        "-y",
        "mcp-remote",
        "http://localhost:8080/mcp",
        "--header",
        "Authorization: Bearer ${CENTSIBLE_PAT}"
      ]
    }
  }
}
```

`mcp-remote` expands `${CENTSIBLE_PAT}` from its environment, so the token never appears in the file. Make
the variable visible to Claude Desktop: on Windows, run `setx CENTSIBLE_PAT cts_pat_...` once and then restart
Claude Desktop. On macOS or Linux, export it in the environment Claude Desktop is started from. Use `https://` for
anything other than localhost. After you restart Claude Desktop, the Centsible tools appear in its tools menu.
