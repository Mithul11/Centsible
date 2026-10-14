import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { accountsApi, mabApi, queryKeys } from '../api/endpoints';
import type { AccountResponse, MabResponse } from '../api/types';
import { AmountField, SelectField } from '../components/Field';
import { MabChart } from '../components/MabChart';
import { Money } from '../components/Money';
import { MonthPicker } from '../components/MonthPicker';
import { ProblemAlert } from '../components/ProblemAlert';
import { StatusBadge } from '../components/StatusBadge';
import { formatLocalDate } from '../lib/dates';
import { LEDGER_AMOUNT, normalizeAmountInput, validateAmount } from '../lib/money';
import { ApiError, mergeFieldErrors } from '../lib/problem';
import { currentMonthInIndia, formatMonth, mabStatusInfo } from '../lib/planning';

function RequirementForm({ account, current, onDone }: { account: AccountResponse; current: string | null; onDone?: () => void }) {
  const queryClient = useQueryClient();
  const [amount, setAmount] = useState(current ?? '');
  const [clientError, setError] = useState<string | null>(null);
  const save = useMutation({
    mutationFn: (value: string) => mabApi.setRequirement(account.id, value),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.mab });
      void queryClient.invalidateQueries({ queryKey: queryKeys.safeToSpend });
      onDone?.();
    },
  });

  const error = mergeFieldErrors(clientError ? { amount: clientError } : {}, save.error, { amount: 'requiredMab' }).amount ?? null;

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const err = validateAmount(amount, LEDGER_AMOUNT, { required: true });
    setError(err);
    if (!err) save.mutate(normalizeAmountInput(amount));
  }

  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-label={`Minimum average balance for ${account.name}`}>
      <AmountField
        label={`Required monthly average balance for ${account.name}`}
        value={amount}
        onChange={(e) => setAmount(e.target.value)}
        error={error}
        hint="As stated by your bank for this account."
        required
      />
      <div className="span-all">
        <ProblemAlert error={save.error} inlineFields={['requiredMab']} />
        <div className="button-row">
          <button type="submit" className="btn btn-primary" disabled={save.isPending}>
            {save.isPending ? 'Saving…' : 'Save requirement'}
          </button>
          {onDone && (
            <button type="button" className="btn" onClick={onDone}>
              Cancel
            </button>
          )}
        </div>
      </div>
    </form>
  );
}

function MabStatusView({ data, currency }: { data: MabResponse; currency: string }) {
  const info = mabStatusInfo(data.status);
  const monthOver = data.requiredDailyBalance === null;
  return (
    <>
      <div className="card">
        <div className="row-between">
          <h2>
            {data.accountName}, {formatMonth(data.month)}
          </h2>
          <StatusBadge info={info} />
        </div>
        {info.description && <p>{info.description}</p>}
        {data.status === 'AT_RISK' && (
          <div className="alert alert-warn" role="alert">
            <p className="alert-title">Balance below what is needed</p>
            <p>
              To meet the requirement, keep at least <Money amount={data.requiredDailyBalance} currency={currency} /> on each of
              the remaining {data.daysRemaining} days. Today&apos;s balance is <Money amount={data.shortfallToday} currency={currency} />{' '}
              short of that.
            </p>
          </div>
        )}
        <dl className="detail-list">
          <dt>Required average</dt>
          <dd>
            <Money amount={data.requiredMab} currency={currency} />
          </dd>
          <dt>Current average</dt>
          <dd>{data.currentAverage === null ? 'No closed days yet' : <Money amount={data.currentAverage} currency={currency} />}</dd>
          <dt>Projected average</dt>
          <dd>
            {data.projectedAverage === null ? '—' : <Money amount={data.projectedAverage} currency={currency} />}
            <span className="muted small"> if today&apos;s balance is kept to month end</span>
          </dd>
          <dt>Needed each remaining day</dt>
          <dd>{monthOver ? 'Month is over' : <Money amount={data.requiredDailyBalance} currency={currency} />}</dd>
          <dt>Current balance</dt>
          <dd>
            <Money amount={data.currentBalance} currency={currency} />
          </dd>
          <dt>Days</dt>
          <dd>
            {data.closedDays} closed, {data.daysRemaining} remaining of {data.daysInMonth}
          </dd>
          <dt>As of</dt>
          <dd>{formatLocalDate(data.asOf)}</dd>
        </dl>
      </div>
      {data.dailyClosings.length > 0 && (
        <section aria-labelledby="closings-title" className="card section-gap">
          <h2 id="closings-title">Daily closing balances</h2>
          <MabChart closings={data.dailyClosings} requiredMab={data.requiredMab} currency={currency} />
          <details>
            <summary>Show as a table</summary>
            <div className="table-wrap">
              <table>
                <caption className="visually-hidden">Daily closing balances</caption>
                <thead>
                  <tr>
                    <th scope="col">Date</th>
                    <th scope="col" className="num">
                      Closing balance
                    </th>
                    <th scope="col">Final</th>
                  </tr>
                </thead>
                <tbody>
                  {data.dailyClosings.map((d) => (
                    <tr key={d.date}>
                      <td className="nowrap">{formatLocalDate(d.date)}</td>
                      <td className="num">
                        <Money amount={d.balance} currency={currency} />
                      </td>
                      <td>{d.isFinal ? 'Yes' : 'Today, so far'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </details>
        </section>
      )}
    </>
  );
}

function AccountMab({ account }: { account: AccountResponse }) {
  const queryClient = useQueryClient();
  const [month, setMonth] = useState(currentMonthInIndia);
  const [editing, setEditing] = useState(false);
  const [confirmRemove, setConfirmRemove] = useState(false);
  const requirement = useQuery({ queryKey: queryKeys.mabRequirement(account.id), queryFn: () => mabApi.getRequirement(account.id) });
  const notSet = requirement.error instanceof ApiError && requirement.error.status === 404;
  const status = useQuery({
    queryKey: queryKeys.mabStatus(account.id, month),
    queryFn: () => mabApi.status(account.id, month),
    enabled: requirement.isSuccess,
  });
  const remove = useMutation({
    mutationFn: () => mabApi.removeRequirement(account.id),
    onSuccess: () => {
      setConfirmRemove(false);
      void queryClient.invalidateQueries({ queryKey: queryKeys.mab });
      void queryClient.invalidateQueries({ queryKey: queryKeys.safeToSpend });
    },
  });

  if (requirement.isPending) return <p role="status">Loading…</p>;
  if (requirement.error && !notSet) return <ProblemAlert error={requirement.error} />;
  if (notSet || editing) {
    return (
      <>
        {notSet && <p>No minimum balance requirement is set for {account.name}.</p>}
        <RequirementForm
          account={account}
          current={requirement.data?.requiredMab ?? null}
          onDone={editing ? () => setEditing(false) : undefined}
        />
      </>
    );
  }
  return (
    <>
      <div className="toolbar">
        <MonthPicker month={month} onChange={setMonth} />
        <button type="button" className="btn" onClick={() => setEditing(true)}>
          Change requirement
        </button>
        {confirmRemove ? (
          <>
            <button type="button" className="btn btn-danger" onClick={() => remove.mutate()} disabled={remove.isPending}>
              {remove.isPending ? 'Removing…' : 'Confirm remove requirement'}
            </button>
            <button type="button" className="btn" onClick={() => setConfirmRemove(false)}>
              Keep
            </button>
          </>
        ) : (
          <button type="button" className="btn btn-danger-outline" onClick={() => setConfirmRemove(true)}>
            Remove requirement
          </button>
        )}
      </div>
      <ProblemAlert error={remove.error} />
      {status.isPending && <p role="status">Calculating…</p>}
      <ProblemAlert error={status.error} />
      {status.data && <MabStatusView data={status.data} currency={account.currency} />}
    </>
  );
}

export function MabPage() {
  const accounts = useQuery({ queryKey: queryKeys.accounts, queryFn: accountsApi.list });
  const banks = (accounts.data ?? []).filter((a) => a.type === 'BANK');
  const [selected, setSelected] = useState('');
  const account = banks.find((a) => a.id === selected) ?? banks[0];

  return (
    <section aria-labelledby="mab-title">
      <h1 id="mab-title">Minimum balance</h1>
      <p className="muted">
        Banks charge a fee when the monthly average of daily closing balances falls below the required amount.
      </p>
      {accounts.isPending && <p role="status">Loading accounts…</p>}
      <ProblemAlert error={accounts.error} />
      {accounts.data && banks.length === 0 && (
        <div className="card">
          <p>No bank accounts yet. Minimum balance applies to bank accounts.</p>
        </div>
      )}
      {account && (
        <>
          {banks.length > 1 && (
            <SelectField label="Account" value={account.id} onChange={(e) => setSelected(e.target.value)} fieldClassName="field-narrow">
              {banks.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.name}
                </option>
              ))}
            </SelectField>
          )}
          <AccountMab key={account.id} account={account} />
        </>
      )}
    </section>
  );
}
