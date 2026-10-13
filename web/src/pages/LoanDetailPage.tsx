import { useMutation, useQuery } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link, useParams } from 'react-router';
import { loansApi, queryKeys } from '../api/endpoints';
import type { InstalmentResponse, LoanResponse, PrepaymentRequest } from '../api/types';
import { AmountField, TextField } from '../components/Field';
import { Money } from '../components/Money';
import { Pagination } from '../components/Pagination';
import { ProblemAlert } from '../components/ProblemAlert';
import { StatusBadge } from '../components/StatusBadge';
import { formatLocalDate } from '../lib/dates';
import { LEDGER_AMOUNT, normalizeAmountInput, validateAmount } from '../lib/money';
import { instalmentStatusInfo } from '../lib/planning';

const PAGE_SIZE = 24;

function ScheduleTable({ loan, rows }: { loan: LoanResponse; rows: InstalmentResponse[] }) {
  // Open on the page holding the first instalment that is not yet paid.
  const firstOpen = rows.findIndex((r) => r.status !== 'PAID');
  const [page, setPage] = useState(() => (firstOpen > 0 ? Math.floor(firstOpen / PAGE_SIZE) : 0));
  const totalPages = Math.max(1, Math.ceil(rows.length / PAGE_SIZE));
  const visible = rows.slice(page * PAGE_SIZE, (page + 1) * PAGE_SIZE);
  const c = loan.currency;

  return (
    <>
      <div className="table-wrap">
        <table>
          <caption className="visually-hidden">
            Repayment schedule for {loan.name}, page {page + 1} of {totalPages}
          </caption>
          <thead>
            <tr>
              <th scope="col" className="num">
                #
              </th>
              <th scope="col">Due date</th>
              <th scope="col" className="num">
                Opening balance
              </th>
              <th scope="col" className="num">
                EMI
              </th>
              <th scope="col" className="num">
                Principal
              </th>
              <th scope="col" className="num">
                Interest
              </th>
              <th scope="col" className="num">
                Closing balance
              </th>
              <th scope="col">Status</th>
              <th scope="col">Matched debit</th>
            </tr>
          </thead>
          <tbody>
            {visible.map((r) => (
              <tr key={r.number} className={r.status === 'MISSED' ? 'row-missed' : undefined}>
                <td className="num">{r.number}</td>
                <td className="nowrap">{formatLocalDate(r.dueDate)}</td>
                <td className="num">
                  <Money amount={r.openingBalance} currency={c} />
                </td>
                <td className="num">
                  <Money amount={r.payment} currency={c} />
                </td>
                <td className="num">
                  <Money amount={r.principal} currency={c} />
                </td>
                <td className="num">
                  <Money amount={r.interest} currency={c} />
                </td>
                <td className="num">
                  <Money amount={r.closingBalance} currency={c} />
                </td>
                <td>{r.status ? <StatusBadge info={instalmentStatusInfo(r.status)} /> : '—'}</td>
                <td>
                  {r.matchedTransactionId ? (
                    <Link to={`/transactions/${encodeURIComponent(r.matchedTransactionId)}`}>
                      View<span className="visually-hidden"> debit for EMI {r.number}</span>
                    </Link>
                  ) : (
                    <span className="muted">—</span>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <Pagination page={page} totalPages={totalPages} totalElements={rows.length} onPage={setPage} />
    </>
  );
}

function PrepaymentForm({ loan }: { loan: LoanResponse }) {
  const [amount, setAmount] = useState('');
  const [after, setAfter] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const simulate = useMutation({ mutationFn: (body: PrepaymentRequest) => loansApi.simulatePrepayment(loan.id, body) });
  const c = loan.currency;

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    const amountError = validateAmount(amount, LEDGER_AMOUNT, { required: true, positive: true });
    if (amountError) next.amount = amountError;
    let afterInstalment: number | undefined;
    if (after.trim()) {
      if (!/^\d{1,3}$/.test(after.trim())) next.after = 'Enter an instalment number, or leave empty.';
      else afterInstalment = Number.parseInt(after.trim(), 10);
    }
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    simulate.mutate({ amount: normalizeAmountInput(amount), afterInstalment });
  }

  const r = simulate.data;
  return (
    <section aria-labelledby="prepay-title" className="card section-gap">
      <h2 id="prepay-title">Prepayment what-if</h2>
      <p className="muted">
        A calculation only. Nothing is paid or saved. It assumes the EMI stays the same and the tenure gets shorter.
      </p>
      <form className="form-grid" onSubmit={onSubmit} noValidate aria-label="Simulate a prepayment">
        <AmountField label="Prepayment amount" value={amount} onChange={(e) => setAmount(e.target.value)} error={errors.amount} required />
        <TextField
          label="After instalment number (optional)"
          inputMode="numeric"
          value={after}
          onChange={(e) => setAfter(e.target.value)}
          error={errors.after}
          hint="Leave empty to apply it after the instalments already due."
          autoComplete="off"
        />
        <div className="span-all">
          <ProblemAlert error={simulate.error} />
          <button type="submit" className="btn btn-primary" disabled={simulate.isPending}>
            {simulate.isPending ? 'Calculating…' : 'Calculate'}
          </button>
        </div>
      </form>
      {r && (
        <div aria-live="polite">
          <h3>Result</h3>
          <dl className="detail-list">
            <dt>Outstanding before prepayment</dt>
            <dd>
              <Money amount={r.outstandingBefore} currency={c} />
            </dd>
            <dt>Prepayment applied</dt>
            <dd>
              <Money amount={r.appliedPrepayment} currency={c} />
            </dd>
            <dt>EMI (unchanged)</dt>
            <dd>
              <Money amount={r.emi} currency={c} />
            </dd>
            <dt>Remaining months without prepayment</dt>
            <dd>{r.baselineMonths}</dd>
            <dt>Remaining months with prepayment</dt>
            <dd>{r.newMonths}</dd>
            <dt>Remaining interest without prepayment</dt>
            <dd>
              <Money amount={r.baselineInterest} currency={c} />
            </dd>
            <dt>Remaining interest with prepayment</dt>
            <dd>
              <Money amount={r.newInterest} currency={c} />
            </dd>
            <dt>Interest saved</dt>
            <dd>
              <Money amount={r.interestSaved} currency={c} />
            </dd>
            <dt>Months saved</dt>
            <dd>{r.monthsSaved}</dd>
          </dl>
        </div>
      )}
    </section>
  );
}

export function LoanDetailPage() {
  const { id = '' } = useParams();
  const status = useQuery({ queryKey: queryKeys.loanStatus(id), queryFn: () => loansApi.status(id), enabled: id !== '' });
  const data = status.data;

  return (
    <section aria-labelledby="loan-title">
      <p>
        <Link to="/loans">Back to loans</Link>
      </p>
      <h1 id="loan-title">{data ? data.loan.name : 'Loan'}</h1>
      {status.isPending && <p role="status">Loading loan…</p>}
      <ProblemAlert error={status.error} />
      {data && (
        <>
          {data.warnings.length > 0 && (
            <div className="alert alert-error" role="alert">
              <p className="alert-title">Missed EMIs</p>
              <ul>
                {data.warnings.map((w, i) => (
                  <li key={i}>{w}</li>
                ))}
              </ul>
            </div>
          )}
          <div className="card">
            <dl className="detail-list">
              <dt>EMI</dt>
              <dd>
                <Money amount={data.loan.emi} currency={data.loan.currency} />
              </dd>
              <dt>Principal</dt>
              <dd>
                <Money amount={data.loan.principal} currency={data.loan.currency} />
              </dd>
              <dt>Rate</dt>
              <dd>{data.loan.annualRatePercent}% a year</dd>
              <dt>Tenure</dt>
              <dd>
                {data.loan.tenureMonths} months from {formatLocalDate(data.loan.firstDueDate)}
              </dd>
              <dt>Total interest</dt>
              <dd>
                <Money amount={data.loan.totalInterest} currency={data.loan.currency} />
              </dd>
              <dt>Total payable</dt>
              <dd>
                <Money amount={data.loan.totalPayable} currency={data.loan.currency} />
              </dd>
              <dt>Scheduled outstanding</dt>
              <dd>
                <Money amount={data.scheduledOutstanding} currency={data.loan.currency} /> as of {formatLocalDate(data.asOf)}
              </dd>
              <dt>Instalments</dt>
              <dd>
                {data.instalmentsPaid} paid of {data.instalmentsDue} due so far
              </dd>
            </dl>
          </div>
          <section aria-labelledby="schedule-title" className="section-gap">
            <h2 id="schedule-title">Repayment schedule</h2>
            <ScheduleTable loan={data.loan} rows={data.instalments} />
          </section>
          <PrepaymentForm loan={data.loan} />
        </>
      )}
    </section>
  );
}
