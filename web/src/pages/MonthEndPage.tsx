import { useQueries, useQuery } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { Link } from 'react-router';
import { accountsApi, budgetsApi, goalsApi, loansApi, mabApi, plansApi, queryKeys, transactionsApi } from '../api/endpoints';
import type { GoalResponse, TransactionFilter } from '../api/types';
import { Money } from '../components/Money';
import { MonthPicker } from '../components/MonthPicker';
import { ProblemAlert } from '../components/ProblemAlert';
import { ProgressBar } from '../components/ProgressBar';
import { StatusBadge } from '../components/StatusBadge';
import { formatLocalDate } from '../lib/dates';
import { ApiError } from '../lib/problem';
import {
  budgetAlertInfo,
  currentMonthInIndia,
  formatMonth,
  goalStatusInfo,
  instalmentStatusInfo,
  mabStatusInfo,
  monthBounds,
  planLineKindLabel,
  shiftMonth,
} from '../lib/planning';

/** Marks data the API cannot provide yet, so the gap is visible rather than papered over. */
function NotAvailable({ children }: { children: ReactNode }) {
  return (
    <p className="alert alert-info">
      <span className="alert-title">Not available yet. </span>
      {children}
    </p>
  );
}

function Section({ id, title, children }: { id: string; title: string; children: ReactNode }) {
  return (
    <section aria-labelledby={id} className="card section-gap">
      <h2 id={id}>{title}</h2>
      {children}
    </section>
  );
}

function PlanSection({ month }: { month: string }) {
  const plans = useQuery({ queryKey: queryKeys.planList(month, false), queryFn: () => plansApi.list(month) });
  const approved = plans.data?.find((p) => p.status === 'APPROVED');
  const drafts = plans.data?.filter((p) => p.status === 'DRAFT').length ?? 0;
  return (
    <Section id="me-plan" title="Your plan for the month">
      {plans.isPending && <p role="status">Loading…</p>}
      <ProblemAlert error={plans.error} />
      {plans.data && !approved && (
        <p>
          No approved plan for {formatMonth(month)}.
          {drafts > 0 && (
            <>
              {' '}
              {drafts} draft{drafts === 1 ? ' is' : 's are'} waiting on <Link to="/plans">Plan review</Link>.
            </>
          )}
        </p>
      )}
      {approved && (
        <>
          <div className="table-wrap">
            <table>
              <caption className="visually-hidden">Approved plan lines</caption>
              <thead>
                <tr>
                  <th scope="col">Type</th>
                  <th scope="col">Category</th>
                  <th scope="col" className="num">
                    Planned
                  </th>
                </tr>
              </thead>
              <tbody>
                {approved.lines.map((l, i) => (
                  <tr key={i}>
                    <td>{planLineKindLabel(l.kind)}</td>
                    <td>{l.category}</td>
                    <td className="num">
                      <Money amount={l.amount} currency={approved.currency} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <dl className="breakdown">
            <dt>Planned income</dt>
            <dd>
              <Money amount={approved.totalIncome} currency={approved.currency} />
            </dd>
            <dt>Planned expenses</dt>
            <dd>
              <Money amount={approved.totalExpense} currency={approved.currency} />
            </dd>
            <dt>Planned savings</dt>
            <dd>
              <Money amount={approved.totalSaving} currency={approved.currency} />
            </dd>
            <dt className="breakdown-total">Planned net</dt>
            <dd className="breakdown-total">
              <Money amount={approved.net} currency={approved.currency} />
            </dd>
          </dl>
          <NotAvailable>A plan-versus-actual comparison (what you actually earned, spent and saved per plan line) needs an API that does not exist yet.</NotAvailable>
        </>
      )}
    </Section>
  );
}

function BudgetSection({ month }: { month: string }) {
  const budgets = useQuery({ queryKey: queryKeys.budgetMonth(month), queryFn: () => budgetsApi.list(month) });
  const { from, to } = monthBounds(month);
  return (
    <Section id="me-budgets" title="Budgets and spending by category">
      {budgets.isPending && <p role="status">Loading…</p>}
      <ProblemAlert error={budgets.error} />
      {budgets.data?.length === 0 && <p>No budgets were set for {formatMonth(month)}.</p>}
      {budgets.data && budgets.data.length > 0 && (
        <div className="table-wrap">
          <table>
            <caption className="visually-hidden">Budgets for {formatMonth(month)}</caption>
            <thead>
              <tr>
                <th scope="col">Category</th>
                <th scope="col" className="num">
                  Budgeted
                </th>
                <th scope="col" className="num">
                  Spent
                </th>
                <th scope="col" className="num">
                  Remaining
                </th>
                <th scope="col">Used</th>
                <th scope="col">Status</th>
              </tr>
            </thead>
            <tbody>
              {budgets.data.map((b) => {
                const info = budgetAlertInfo(b.alert);
                return (
                  <tr key={b.id}>
                    <td>
                      <Link to={`/transactions?from=${from}&to=${to}&category=${encodeURIComponent(b.category)}`}>{b.category}</Link>
                    </td>
                    <td className="num">
                      <Money amount={b.budgeted} currency={b.currency} />
                    </td>
                    <td className="num">
                      <Money amount={b.spent} currency={b.currency} />
                    </td>
                    <td className="num">
                      <Money amount={b.remaining} currency={b.currency} />
                    </td>
                    <td className="progress-cell">
                      <ProgressBar percent={b.percentUsed} tone={info.tone} label="used" />
                    </td>
                    <td>
                      <StatusBadge info={info} />
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      <NotAvailable>
        Spending totals for categories without a budget, and total income and spending for the month, need a summary endpoint. Centsible
        never adds up money in the browser, so only budgeted categories are shown.{' '}
        <Link to={`/transactions?from=${from}&to=${to}`}>See every transaction in {formatMonth(month)}</Link>.
      </NotAvailable>
      <UncategorizedCount month={month} />
    </Section>
  );
}

function UncategorizedCount({ month }: { month: string }) {
  const { from, to } = monthBounds(month);
  const filter: TransactionFilter = { from, to, uncategorized: true, page: 0, size: 1 };
  const result = useQuery({ queryKey: queryKeys.transactionSearch(filter), queryFn: () => transactionsApi.search(filter) });
  const n = result.data?.totalElements ?? 0;
  if (n === 0) return null;
  return (
    <p className="alert alert-warn">
      {n} transaction{n === 1 ? ' is' : 's are'} uncategorized in {formatMonth(month)}, so {n === 1 ? 'it is' : 'they are'} not counted in any
      budget. <Link to={`/transactions?from=${from}&to=${to}&uncategorized=true`}>Categorize them</Link>
    </p>
  );
}

function GoalContributions({ goal, month }: { goal: GoalResponse; month: string }) {
  const list = useQuery({ queryKey: queryKeys.goalContributions(goal.id), queryFn: () => goalsApi.contributions(goal.id) });
  const inMonth = (list.data ?? []).filter((c) => c.date.startsWith(`${month}-`));
  if (list.error) return <ProblemAlert error={list.error} />;
  if (!list.data) return null;
  if (inMonth.length === 0) return <p className="muted small">No contributions in {formatMonth(month)}.</p>;
  return (
    <ul className="small">
      {inMonth.map((c) => (
        <li key={c.id}>
          {formatLocalDate(c.date)}: <Money amount={c.amount} currency={c.currency} />
          {c.note && <span className="muted untrusted-text"> ({c.note})</span>}
        </li>
      ))}
    </ul>
  );
}

function GoalSection({ month }: { month: string }) {
  const goals = useQuery({ queryKey: queryKeys.goalList(false), queryFn: () => goalsApi.list(false) });
  return (
    <Section id="me-goals" title="Savings goals">
      <NotAvailable>Goal progress as it stood at the end of a past month is not stored, so the progress below is as of today.</NotAvailable>
      {goals.isPending && <p role="status">Loading…</p>}
      <ProblemAlert error={goals.error} />
      {goals.data?.length === 0 && <p>No active savings goals.</p>}
      {goals.data && goals.data.length > 0 && (
        <ul className="plain-list stack">
          {goals.data.map((g) => {
            const info = goalStatusInfo(g.status);
            return (
              <li key={g.id}>
                <div className="row-between">
                  <h3>{g.name}</h3>
                  <StatusBadge info={info} />
                </div>
                <ProgressBar percent={g.percentSaved} tone={g.status === 'ACHIEVED' ? 'ok' : 'neutral'} label="saved so far" />
                <p className="small">
                  <Money amount={g.saved} currency={g.currency} /> of <Money amount={g.targetAmount} currency={g.currency} /> by{' '}
                  {formatLocalDate(g.targetDate)}
                </p>
                <p className="small">Contributions in {formatMonth(month)}:</p>
                <GoalContributions goal={g} month={month} />
              </li>
            );
          })}
        </ul>
      )}
    </Section>
  );
}

function LoanSection({ month }: { month: string }) {
  const loans = useQuery({ queryKey: queryKeys.loans, queryFn: loansApi.list });
  const statuses = useQueries({
    queries: (loans.data ?? []).map((l) => ({ queryKey: queryKeys.loanStatus(l.id), queryFn: () => loansApi.status(l.id) })),
  });
  return (
    <Section id="me-loans" title="EMIs due this month">
      {loans.isPending && <p role="status">Loading…</p>}
      <ProblemAlert error={loans.error} />
      {loans.data?.length === 0 && <p>No loans.</p>}
      {loans.data && loans.data.length > 0 && (
        <div className="table-wrap">
          <table>
            <caption className="visually-hidden">EMIs due in {formatMonth(month)}</caption>
            <thead>
              <tr>
                <th scope="col">Loan</th>
                <th scope="col">Due</th>
                <th scope="col" className="num">
                  EMI
                </th>
                <th scope="col">Status</th>
              </tr>
            </thead>
            <tbody>
              {loans.data.map((loan, i) => {
                const status = statuses[i];
                const due = (status?.data?.instalments ?? []).filter((inst) => inst.dueDate.startsWith(`${month}-`));
                if (status?.isPending) {
                  return (
                    <tr key={loan.id}>
                      <td>{loan.name}</td>
                      <td colSpan={3}>Loading…</td>
                    </tr>
                  );
                }
                if (status?.error) {
                  return (
                    <tr key={loan.id}>
                      <td>{loan.name}</td>
                      <td colSpan={3}>
                        <ProblemAlert error={status.error} />
                      </td>
                    </tr>
                  );
                }
                if (due.length === 0) {
                  return (
                    <tr key={loan.id}>
                      <td>
                        <Link to={`/loans/${encodeURIComponent(loan.id)}`}>{loan.name}</Link>
                      </td>
                      <td colSpan={3} className="muted">
                        No EMI due this month
                      </td>
                    </tr>
                  );
                }
                return due.map((inst) => {
                  const info = instalmentStatusInfo(inst.status);
                  return (
                    <tr key={`${loan.id}-${inst.number}`} className={inst.status === 'MISSED' ? 'row-missed' : undefined}>
                      <td>
                        <Link to={`/loans/${encodeURIComponent(loan.id)}`}>{loan.name}</Link> (#{inst.number})
                      </td>
                      <td className="nowrap">{formatLocalDate(inst.dueDate)}</td>
                      <td className="num">
                        <Money amount={inst.payment} currency={loan.currency} />
                      </td>
                      <td>
                        <StatusBadge info={info} />
                      </td>
                    </tr>
                  );
                });
              })}
            </tbody>
          </table>
        </div>
      )}
    </Section>
  );
}

function MabSection({ month }: { month: string }) {
  const accounts = useQuery({ queryKey: queryKeys.accounts, queryFn: accountsApi.list });
  const banks = (accounts.data ?? []).filter((a) => a.type === 'BANK');
  const statuses = useQueries({
    queries: banks.map((a) => ({ queryKey: queryKeys.mabStatus(a.id, month), queryFn: () => mabApi.status(a.id, month) })),
  });
  return (
    <Section id="me-mab" title="Minimum balance by account">
      {accounts.isPending && <p role="status">Loading…</p>}
      <ProblemAlert error={accounts.error} />
      {accounts.data && banks.length === 0 && <p>No bank accounts.</p>}
      {banks.length > 0 && (
        <ul className="plain-list stack">
          {banks.map((a, i) => {
            const s = statuses[i];
            const notSet = s?.error instanceof ApiError && s.error.status === 404;
            return (
              <li key={a.id}>
                <div className="row-between">
                  <h3>{a.name}</h3>
                  {s?.data && <StatusBadge info={mabStatusInfo(s.data.status)} />}
                </div>
                {s?.isPending && <p role="status">Calculating…</p>}
                {notSet && <p className="muted">No minimum balance requirement set.</p>}
                {s?.error && !notSet && <ProblemAlert error={s.error} />}
                {s?.data && (
                  <dl className="detail-list">
                    <dt>Required average</dt>
                    <dd>
                      <Money amount={s.data.requiredMab} currency={a.currency} />
                    </dd>
                    <dt>Average achieved</dt>
                    <dd>{s.data.currentAverage === null ? 'No closed days' : <Money amount={s.data.currentAverage} currency={a.currency} />}</dd>
                    <dt>Days counted</dt>
                    <dd>
                      {s.data.closedDays} of {s.data.daysInMonth}
                    </dd>
                  </dl>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </Section>
  );
}

export function MonthEndPage() {
  const thisMonth = currentMonthInIndia();
  const [month, setMonth] = useState(() => shiftMonth(thisMonth, -1));
  const inProgress = month >= thisMonth;
  return (
    <section aria-labelledby="month-end-title">
      <h1 id="month-end-title">Month-end review</h1>
      <p className="muted">How {formatMonth(month)} went. All figures are calculated by Centsible.</p>
      <MonthPicker month={month} onChange={setMonth} label="Review month" />
      {inProgress && <p className="alert alert-info">{formatMonth(month)} is not over yet, so these figures will still change.</p>}
      <PlanSection month={month} />
      <BudgetSection month={month} />
      <LoanSection month={month} />
      <MabSection month={month} />
      <GoalSection month={month} />
    </section>
  );
}
