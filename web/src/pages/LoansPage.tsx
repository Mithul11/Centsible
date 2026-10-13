import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { accountsApi, loansApi, queryKeys } from '../api/endpoints';
import type { CreateLoanRequest } from '../api/types';
import { AmountField, SelectField, TextField } from '../components/Field';
import { Money } from '../components/Money';
import { ProblemAlert } from '../components/ProblemAlert';
import { formatLocalDate } from '../lib/dates';
import { LEDGER_AMOUNT, normalizeAmountInput, validateAmount } from '../lib/money';
import { useActionKey } from '../lib/useActionKey';

const RATE = /^\d{1,3}(\.\d{1,4})?$/;

function CreateLoanForm({ onDone }: { onDone: () => void }) {
  const queryClient = useQueryClient();
  const actionKey = useActionKey();
  const accounts = useQuery({ queryKey: queryKeys.accounts, queryFn: accountsApi.list });
  const [name, setName] = useState('');
  const [principal, setPrincipal] = useState('');
  const [rate, setRate] = useState('');
  const [tenure, setTenure] = useState('');
  const [firstDueDate, setFirstDueDate] = useState('');
  const [accountId, setAccountId] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});

  const create = useMutation({
    mutationFn: (body: CreateLoanRequest) => loansApi.create(body, actionKey.keyFor(body)),
    onSuccess: () => {
      actionKey.complete();
      void queryClient.invalidateQueries({ queryKey: queryKeys.loans });
      void queryClient.invalidateQueries({ queryKey: queryKeys.safeToSpend });
      onDone();
    },
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    if (!name.trim()) next.name = 'Enter a name.';
    const principalError = validateAmount(principal, LEDGER_AMOUNT, { required: true, positive: true });
    if (principalError) next.principal = principalError;
    const rateText = rate.trim().replace(/%$/, '');
    if (!RATE.test(rateText)) next.rate = 'Enter the yearly rate as a number, e.g. 8.65 (0 for interest-free).';
    const months = /^\d{1,3}$/.test(tenure.trim()) ? Number.parseInt(tenure.trim(), 10) : 0;
    if (months < 1 || months > 600) next.tenure = 'Enter a tenure from 1 to 600 months.';
    if (!firstDueDate) next.firstDueDate = 'Choose the first EMI date.';
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    const body: CreateLoanRequest = {
      name: name.trim(),
      principal: normalizeAmountInput(principal),
      annualRatePercent: rateText,
      tenureMonths: months,
      firstDueDate,
    };
    if (accountId) body.accountId = accountId;
    create.mutate(body);
  }

  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-labelledby="new-loan-title">
      <h2 id="new-loan-title" className="span-all">
        New loan
      </h2>
      <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} error={errors.name} maxLength={100} required />
      <AmountField label="Principal" value={principal} onChange={(e) => setPrincipal(e.target.value)} error={errors.principal} required />
      <TextField
        label="Interest rate (% a year)"
        inputMode="decimal"
        value={rate}
        onChange={(e) => setRate(e.target.value)}
        error={errors.rate}
        autoComplete="off"
        required
      />
      <TextField
        label="Tenure (months)"
        inputMode="numeric"
        value={tenure}
        onChange={(e) => setTenure(e.target.value)}
        error={errors.tenure}
        autoComplete="off"
        required
      />
      <TextField
        label="First EMI date"
        type="date"
        value={firstDueDate}
        onChange={(e) => setFirstDueDate(e.target.value)}
        error={errors.firstDueDate}
        required
      />
      <SelectField
        label="EMI paid from (optional)"
        value={accountId}
        onChange={(e) => setAccountId(e.target.value)}
        hint="Used to match EMI debits so instalments show as paid."
      >
        <option value="">Not set</option>
        {accounts.data?.map((a) => (
          <option key={a.id} value={a.id}>
            {a.name}
          </option>
        ))}
      </SelectField>
      <div className="span-all">
        <p className="muted small">Centsible calculates the EMI and the full repayment schedule when you save.</p>
        <ProblemAlert error={create.error} />
        <div className="button-row">
          <button type="submit" className="btn btn-primary" disabled={create.isPending}>
            {create.isPending ? 'Saving…' : 'Save loan'}
          </button>
          <button type="button" className="btn" onClick={onDone}>
            Cancel
          </button>
        </div>
      </div>
    </form>
  );
}

export function LoansPage() {
  const [creating, setCreating] = useState(false);
  const loans = useQuery({ queryKey: queryKeys.loans, queryFn: loansApi.list });

  return (
    <section aria-labelledby="loans-title">
      <div className="page-header">
        <h1 id="loans-title">Loans &amp; EMIs</h1>
        {!creating && (
          <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
            Add loan
          </button>
        )}
      </div>
      {creating && <CreateLoanForm onDone={() => setCreating(false)} />}
      {loans.isPending && <p role="status">Loading loans…</p>}
      <ProblemAlert error={loans.error} />
      {loans.data?.length === 0 && !creating && (
        <div className="card">
          <p>No loans yet. Add a home, car, personal or education loan to track its EMIs.</p>
        </div>
      )}
      {loans.data && loans.data.length > 0 && (
        <ul className="card-grid">
          {loans.data.map((loan) => (
            <li key={loan.id} className="card">
              <h2 className="account-name">{loan.name}</h2>
              <dl className="detail-list">
                <dt>EMI</dt>
                <dd>
                  <Money amount={loan.emi} currency={loan.currency} />
                </dd>
                <dt>Principal</dt>
                <dd>
                  <Money amount={loan.principal} currency={loan.currency} />
                </dd>
                <dt>Rate</dt>
                <dd>{loan.annualRatePercent}% a year</dd>
                <dt>Tenure</dt>
                <dd>
                  {loan.tenureMonths} months from {formatLocalDate(loan.firstDueDate)}
                </dd>
                <dt>Total interest</dt>
                <dd>
                  <Money amount={loan.totalInterest} currency={loan.currency} />
                </dd>
              </dl>
              <Link to={`/loans/${encodeURIComponent(loan.id)}`}>
                Schedule and status<span className="visually-hidden"> for {loan.name}</span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
