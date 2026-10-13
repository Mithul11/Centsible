# Centsible web

React + Vite + TypeScript (strict) frontend for Centsible. Server state uses TanStack Query and routing uses React Router.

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
- `src/components/ProposalActions.tsx` is the shared Approve / Edit / Reject control for agent proposals. It is not
  used by any screen yet.

## Layout

```
src/api/         fetch client, in-memory session, endpoint functions, DTO types
src/auth/        session hook and route guard
src/components/  shared UI (fields, money, problem alert, proposal actions, layout)
src/import/      import screen (statement, quick entry, manual) and preview review
src/lib/         money, dates, problem details, idempotency (all unit-tested)
src/pages/       accounts, transactions, categories, tokens, login/signup, placeholders
```
