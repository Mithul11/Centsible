import { useQueries, useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { budgetsApi, insightsApi, loansApi, queryKeys } from '../api/endpoints';
import type { BudgetResponse, InstalmentResponse, LoanStatusResponse, SafeToSpendResponse } from '../api/types';
import { Money } from '../components/Money';
import { ProblemAlert } from '../components/ProblemAlert';
import { ProgressBar } from '../components/ProgressBar';
import { StatusBadge } from '../components/StatusBadge';
import { formatLocalDate } from '../lib/dates';
import { budgetAlertInfo, currentMonthInIndia, formatMonth, instalmentStatusInfo, safeToSpendInfo } from '../lib/planning';

function SafeToSpendCard({ data }: { data: SafeToSpendResponse }) {
  const info = safeToSpendInfo(data.shortfall ? 'SHORTFALL' : data.status);
  const c = data.currency;
  return (
    <div className={`card safe-card ${data.shortfall ? 'safe-card-shortfall' : ''}`}>
      <div className="safe-headline">
        <div>
          <p className="muted small">Safe to spend per day, {data.daysRemaining} day{data.daysRemaining === 1 ? '' : 's'} left (including today)</p>
          <Money amount={data.perDay} currency={c} className="money-hero" />
        </div>
        <StatusBadge info={info} />
      </div>
      {data.shortfall && (
        <div className="alert alert-error" role="alert">
          <p className="alert-title">Shortfall this month</p>
          <p>
            This month&apos;s commitments are more than your available balance. The amount left to spend this month is{' '}
            <Money amount={data.spendableThisMonth} currency={c} />.
          </p>
        </div>
      )}
      <h3>How this is worked out</h3>
      <dl className="breakdown">
        <dt>Available balance</dt>
        <dd>
          <Money amount={data.availableBalance} currency={c} />
        </dd>
        <dt>Less EMIs due before month end</dt>
        <dd>
          <Money amount={data.upcomingEmis} currency={c} />
        </dd>
        <dt>Less minimum balance reserve</dt>
        <dd>
          <Money amount={data.mabReserve} currency={c} />
        </dd>
        <dt>Less remaining fixed costs</dt>
        <dd>
          <Money amount={data.remainingFixedCosts} currency={c} />
        </dd>
        <dt>Less savings goal amounts</dt>
        <dd>
          <Money amount={data.savingsGoal} currency={c} />
        </dd>
        <dt className="breakdown-total">Left to spend this month</dt>
        <dd className="breakdown-total">
          <Money amount={data.spendableThisMonth} currency={c} />
        </dd>
      </dl>
      <p className="muted small">
        Calculated by Centsible for {formatLocalDate(data.today)} across {data.includedAccounts.length} account
        {data.includedAccounts.length === 1 ? '' : 's'}.
      </p>
    </div>
  );
}

function BudgetSummary({ budgets, month }: { budgets: BudgetResponse[]; month: string }) {
  const alerts = budgets.filter((b) => b.alert !== 'NONE');
  if (budgets.length === 0) {
    return (
      <p>
        No budgets for {formatMonth(month)}. <Link to="/budgets">Set up budgets</Link>
      </p>
    );
  }
  return (
    <>
      {alerts.length > 0 && (
        <div className="alert alert-warn">
          <p className="alert-title">Budget alerts</p>
          <ul>
            {alerts.map((b) => (
              <li key={b.id}>
                {b.category}: {budgetAlertInfo(b.alert).label} ({b.percentUsed}% used)
              </li>
            ))}
          </ul>
        </div>
      )}
      <ul className="plain-list">
        {budgets.map((b) => {
          const info = budgetAlertInfo(b.alert);
          return (
            <li key={b.id} className="budget-row">
              <div className="row-between">
                <strong>{b.category}</strong>
                <StatusBadge info={info} />
              </div>
              <ProgressBar percent={b.percentUsed} tone={info.tone} label="used" />
              <p className="small muted">
                <Money amount={b.spent} currency={b.currency} /> of <Money amount={b.budgeted} currency={b.currency} /> spent,{' '}
                <Money amount={b.remaining} currency={b.currency} /> remaining
              </p>
            </li>
          );
        })}
      </ul>
    </>
  );
}

function EmiRow({ loan, row }: { loan: LoanStatusResponse; row: InstalmentResponse }) {
  return (
    <li className="row-between emi-row">
      <span>
        <Link to={`/loans/${encodeURIComponent(loan.loan.id)}`}>{loan.loan.name}</Link>, EMI {row.number} due{' '}
        {formatLocalDate(row.dueDate)}: <Money amount={row.payment} currency={loan.loan.currency} />
      </span>
      <StatusBadge info={instalmentStatusInfo(row.status)} />
    </li>
  );
}

function EmiSummary() {
  const loans = useQuery({ queryKey: queryKeys.loans, queryFn: loansApi.list });
  const statuses = useQueries({
    queries: (loans.data ?? []).map((loan) => ({
      queryKey: queryKeys.loanStatus(loan.id),
      queryFn: () => loansApi.status(loan.id),
    })),
  });

  if (loans.isPending) return <p role="status">Loading loans…</p>;
  if (loans.error) return <ProblemAlert error={loans.error} />;
  if (loans.data.length === 0) {
    return (
      <p>
        No loans recorded. <Link to="/loans">Add a loan</Link>
      </p>
    );
  }
  return (
    <>
      {statuses.map((s, i) => {
        const key = loans.data[i]?.id ?? i;
        if (s.error) return <ProblemAlert key={key} error={s.error} />;
        if (!s.data) return null;
        const loan = s.data;
        const attention = loan.instalments.filter((r) => r.status === 'MISSED' || r.status === 'DUE');
        const next = loan.instalments.find((r) => r.status === 'UPCOMING');
        return (
          <div key={key} className="emi-loan">
            {loan.warnings.length > 0 && (
              <div className="alert alert-error" role="alert">
                <p className="alert-title">Missed EMI{loan.warnings.length === 1 ? '' : 's'} on {loan.loan.name}</p>
                <ul>
                  {loan.warnings.map((w, j) => (
                    <li key={j}>{w}</li>
                  ))}
                </ul>
              </div>
            )}
            <ul className="plain-list">
              {attention.map((row) => (
                <EmiRow key={row.number} loan={loan} row={row} />
              ))}
              {next && <EmiRow loan={loan} row={next} />}
              {attention.length === 0 && !next && (
                <li>
                  {loan.loan.name}: no upcoming instalments.
                </li>
              )}
            </ul>
          </div>
        );
      })}
    </>
  );
}

function RecurringSummary() {
  const recurring = useQuery({ queryKey: queryKeys.recurring, queryFn: () => insightsApi.recurring() });
  if (recurring.isPending) return <p role="status">Loading recurring expenses…</p>;
  if (recurring.error) return <ProblemAlert error={recurring.error} />;
  if (recurring.data.length === 0) return <p>No recurring expenses detected yet.</p>;
  return (
    <div className="table-wrap">
      <table>
        <caption className="visually-hidden">Recurring expenses</caption>
        <thead>
          <tr>
            <th scope="col">Expense</th>
            <th scope="col">Seen</th>
            <th scope="col" className="num">
              Typical amount
            </th>
            <th scope="col">Next expected</th>
            <th scope="col" className="num">
              Expected amount
            </th>
          </tr>
        </thead>
        <tbody>
          {recurring.data.map((r) => (
            <tr key={r.key}>
              <td className="description-cell">
                {r.category ?? r.key}
                {r.category && <span className="muted small block">{r.key}</span>}
              </td>
              <td>{r.occurrences} times</td>
              <td className="num">
                <Money amount={r.typicalAmount} currency={r.currency} />
              </td>
              <td className="nowrap">{formatLocalDate(r.nextExpectedDate)}</td>
              <td className="num">
                <Money amount={r.nextExpectedAmount} currency={r.currency} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function HomePage() {
  const month = currentMonthInIndia();
  const safe = useQuery({ queryKey: queryKeys.safeToSpend, queryFn: insightsApi.safeToSpend });
  const budgets = useQuery({ queryKey: queryKeys.budgetMonth(month), queryFn: () => budgetsApi.list(month) });

  return (
    <section aria-labelledby="home-title">
      <h1 id="home-title">Home</h1>
      <div className="home-grid">
        <section aria-labelledby="safe-title" className="home-safe">
          <h2 id="safe-title">Safe to spend today</h2>
          {safe.isPending && <p role="status">Calculating…</p>}
          <ProblemAlert error={safe.error} />
          {safe.data && <SafeToSpendCard data={safe.data} />}
        </section>
        <section aria-labelledby="budget-title" className="card">
          <h2 id="budget-title">Budgets for {formatMonth(month)}</h2>
          {budgets.isPending && <p role="status">Loading budgets…</p>}
          <ProblemAlert error={budgets.error} />
          {budgets.data && <BudgetSummary budgets={budgets.data} month={month} />}
        </section>
        <section aria-labelledby="emi-title" className="card">
          <h2 id="emi-title">EMIs</h2>
          <EmiSummary />
        </section>
        <section aria-labelledby="recurring-title" className="card home-wide">
          <h2 id="recurring-title">Recurring expenses</h2>
          <RecurringSummary />
        </section>
      </div>
    </section>
  );
}
