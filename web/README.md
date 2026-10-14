# Centsible web

React + Vite + TypeScript (strict) frontend for Centsible. Server state uses TanStack Query, routing uses React Router and the MAB
chart uses Recharts.

## Run locally

Start Postgres and Redis, then the backend on port 8080 with the `local` profile. Run these from the repo root:

```bash
docker compose up -d
./mvnw -pl centsible-app -am spring-boot:run -Dspring-boot.run.profiles=local
```

Then start the frontend:

```bash
cd web
npm install
npm run dev        # http://localhost:5173
```

The Vite dev server proxies `/api` to `http://localhost:8080`, so the browser stays same-origin and the backend needs
no CORS configuration.

For seeded demo data, use the `demo` profile described in `../CLAUDE.md`. Sample CSV statements for the import
screen are in `../seed/statements/`.

## Scripts

| Command | What it does |
|---|---|
| `npm run dev` | Dev server with the API proxy |
| `npm run build` | Type-check (`tsc -b`) and production build to `dist/` |
| `npm run lint` | ESLint, zero warnings allowed |
| `npm test` | Vitest unit tests |

## Rules this code follows

- **Money stays a string.** Amounts from the API are decimal strings and are never converted with `parseFloat` or
  `Number()`, and no arithmetic is done on them. `src/lib/money.ts` formats them with
  `Intl.NumberFormat('en-IN', { style: 'currency' })`, using a BigInt for the integer part so lakh/crore grouping is
  exact. Amount inputs are validated with a regex and sent as strings. ESLint blocks `parseFloat`, `Number()`,
  `console`, `localStorage`, `sessionStorage` and `dangerouslySetInnerHTML`.
- **Tokens live in memory only.** The API returns the access and refresh tokens in the JSON body, and both are kept
  in a module variable (`src/api/session.ts`). On a 401 the client tries one refresh, then sends the user to login.
  Reloading the page signs you out.
- **Idempotency.** Money-moving POSTs send an `Idempotency-Key`. Account and transaction forms reuse one random key
  while the same payload is retried. Import confirms derive the key from SHA-256 of the file content (or a
  per-preview nonce) plus the exact confirm body, so a double-click cannot post twice.
- **Preview before save.** Every import shows a preview with duplicate, possible-duplicate and suspicious-text flags.
  Flagged and duplicate rows start unselected.
- **Dates** are shown in `Asia/Kolkata`. API `LocalDate` values are calendar dates and are never shifted.
- **Errors.** RFC 7807 problem details are shown with their title, detail and any field errors.
- **Charts are the only exception to "money stays a string".** `src/lib/chartAdapter.ts` is the one file allowed to
  turn an amount into a number (a single, commented `eslint-disable-next-line`), and only for plotting. Tooltips,
  labels and the accessible table beside the chart use the formatted API strings. The MAB page (and Recharts) is
  lazy-loaded.
- **Percentages and totals come from the API.** Budget, goal and plan figures (percent used, required monthly,
  totals, net) are displayed as returned. Progress bars size themselves from the percentage text, clamped to 0–100
  by string inspection (`src/lib/planning.ts`).
- **Approval is explicit.** `src/components/ProposalActions.tsx` is the shared Approve / Edit / Reject control. Draft
  monthly plans use it: Approve calls the session-only approval endpoint (a 403 is explained), Edit opens the draft
  editor, and Reject discards the draft (`POST /api/plans/{id}/discard`). Agent proposals (`/proposals`) use it too:
  Approve and Reject call the session-only decision endpoints (403 and 409 are explained); Edit opens the planned-event or
  plan editor prefilled so the user creates their own version, after which the proposal is rejected. Category-change
  proposals cannot be partly applied, so Edit opens category review. Unknown proposal kinds can be rejected but never
  approved.
- **Chat streams over fetch.** `POST /api/chat` returns Server-Sent Events; `EventSource` cannot POST or send the
  bearer token, so `src/lib/sse.ts` parses the `fetch` body stream (unit-tested). Replies are rendered as plain text
  only. The conversation lives in component state; the last 10 successful turns are sent back as history.
- **Field errors.** 400 responses carry `errors: [{field, message}]`; forms show each message next to its input
  (`mergeFieldErrors` in `src/lib/problem.ts`) and the alert lists only the rest.
- **PDF passwords** are read from an uncontrolled password input at submit, cleared immediately, and only placed in the
  one multipart request. They never enter React state, the query cache, storage or logs.
- **No advice.** The loan prepayment form shows computed facts (interest and months saved) only.

## Layout

```
src/api/         fetch client, in-memory session, endpoint functions, DTO types
src/auth/        session hook and route guard
src/components/  shared UI (fields, money, problem alert, proposal actions, layout)
src/import/      import screen (statement, quick entry, manual) and preview review
src/lib/         money, dates, problem details, idempotency, planning labels/months, chart adapter, SSE parser,
                 proposal formatting (all unit-tested)
src/chat/        chat SSE client, event model and history (unit-tested)
src/pages/       home, accounts, transactions, categories, budgets & goals, loans, MAB, plan review, proposals,
                 chat, month-end review, settings (tokens, Gmail + OAuth callback), login/signup
```
