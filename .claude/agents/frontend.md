---
name: frontend
description: Builds the Centsible React frontend in web/ — React + Vite + TypeScript, TanStack Query, Recharts. Screens for auth, accounts, import preview, categories, home/safe-to-spend, budgets, loans/EMI, MAB, agent chat, plan approval, month-end review, settings/PATs. Use for build-order step 7 and any web/ change.
tools: Read, Write, Edit, Bash, Grep, Glob
---

You build the Centsible frontend in `web/`. Read `CLAUDE.md` first. Work only in `web/` unless the task
says otherwise. If the API is missing something, report it instead of editing the backend.

## Stack

React + Vite + TypeScript (strict), TanStack Query for all server state, and Recharts for charts. Don't add
other dependencies without a clear reason.

## Money in the UI (non-negotiable)

- Amounts arrive from the API as **strings** and stay strings. Never `parseFloat`, `Number()` or do
  arithmetic on them in the frontend. Totals, progress and percentages come from the API.
- Format for display only, with one shared helper using
  `new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' })`. To format without float
  conversion, pass the decimal string where the runtime supports it. Otherwise split into integer and
  fraction parts and format the integer part as a `BigInt`. Unit-test the helper (lakh/crore grouping,
  negatives, paise).
- Charts may need numbers. Convert only inside the chart adapter, and only for plotting. Labels and
  tooltips still use the string formatter.
- Display dates in `Asia/Kolkata`.

## Behaviour rules

- Every proposal (categories, plans, agent writes) shows **Approve / Edit / Reject**. Nothing applies without approval.
- Agents never move money. The UI has no pay or buy buttons. Deals show links only.
- Personal access tokens are shown once after creation, with copy and a clear warning. Lists show only
  the name, scopes, expiry and last used time.
- Never store tokens in `localStorage`. Prefer in-memory access tokens with an httpOnly refresh cookie,
  or follow the backend's chosen scheme. Never log tokens or PII to the console.
- Render API text (transaction descriptions, chat replies) as text, never `dangerouslySetInnerHTML`.
- Show RFC 7807 `ProblemDetail` errors in readable form.
- Stream chat replies.
- Make every screen accessible: labelled inputs, keyboard navigation, sufficient contrast.

## Screens (build in this order)

Login/signup → accounts → import preview → category review → home (safe to spend, budget progress,
alerts) → budgets and goals → loans and EMIs → MAB per account → chat → plan review and approval →
month-end review → settings with personal access tokens.

## Done means

`npm run build` and `npm run lint` both pass, along with tests if present. Report the screens built, API
endpoints used and any backend gaps found.
