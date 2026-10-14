import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { accountsApi, queryKeys } from '../api/endpoints';
import { USER_ACCOUNT_TYPES, type AccountType, type CreateAccountRequest } from '../api/types';
import { AmountField, SelectField, TextField } from '../components/Field';
import { Money } from '../components/Money';
import { ProblemAlert } from '../components/ProblemAlert';
import { mergeFieldErrors } from '../lib/problem';
import { formatInstant, todayInIndia } from '../lib/dates';
import { normalizeAmountInput, SIGNED_LEDGER_AMOUNT, validateAmount } from '../lib/money';
import { accountTypeLabel } from '../lib/labels';
import { useActionKey } from '../lib/useActionKey';

function CreateAccountForm({ onDone }: { onDone: () => void }) {
  const queryClient = useQueryClient();
  const actionKey = useActionKey();
  const [name, setName] = useState('');
  const [type, setType] = useState<AccountType>('BANK');
  const [currency, setCurrency] = useState('INR');
  const [openingBalance, setOpeningBalance] = useState('');
  const [openingDate, setOpeningDate] = useState(todayInIndia());
  const [clientErrors, setErrors] = useState<Record<string, string>>({});

  const create = useMutation({
    mutationFn: (body: CreateAccountRequest) => accountsApi.create(body, actionKey.keyFor(body)),
    onSuccess: () => {
      actionKey.complete();
      void queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
      void queryClient.invalidateQueries({ queryKey: queryKeys.transactions });
      onDone();
    },
  });
  const errors = mergeFieldErrors(clientErrors, create.error, { name: 'name', currency: 'currency', openingBalance: 'openingBalance' });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    if (!name.trim()) next.name = 'Enter a name.';
    const code = currency.trim().toUpperCase();
    if (!/^[A-Z]{3}$/.test(code)) next.currency = 'Use a 3-letter currency code, e.g. INR.';
    const balanceError = validateAmount(openingBalance, SIGNED_LEDGER_AMOUNT);
    if (balanceError) next.openingBalance = balanceError;
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    const balance = normalizeAmountInput(openingBalance);
    const body: CreateAccountRequest = { name: name.trim(), type, currency: code };
    if (balance) {
      body.openingBalance = balance;
      body.openingDate = openingDate || undefined;
    }
    create.mutate(body);
  }

  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-labelledby="new-account-title">
      <h2 id="new-account-title" className="span-all">
        New account
      </h2>
      <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} error={errors.name} maxLength={100} required />
      <SelectField label="Type" value={type} onChange={(e) => setType(e.target.value as AccountType)}>
        {USER_ACCOUNT_TYPES.map((t) => (
          <option key={t} value={t}>
            {accountTypeLabel(t)}
          </option>
        ))}
      </SelectField>
      <TextField
        label="Currency"
        value={currency}
        onChange={(e) => setCurrency(e.target.value)}
        error={errors.currency}
        maxLength={3}
        autoComplete="off"
        hint="Imports support INR accounts only."
      />
      <AmountField
        label="Opening balance (optional)"
        value={openingBalance}
        onChange={(e) => setOpeningBalance(e.target.value)}
        error={errors.openingBalance}
        hint="Use a minus sign for card dues, e.g. -4500.00."
      />
      <TextField
        label="Opening balance date"
        type="date"
        value={openingDate}
        onChange={(e) => setOpeningDate(e.target.value)}
        disabled={!openingBalance.trim()}
      />
      <div className="span-all">
        <ProblemAlert error={create.error} inlineFields={['name', 'currency', 'openingBalance']} />
        <div className="button-row">
          <button type="submit" className="btn btn-primary" disabled={create.isPending}>
            {create.isPending ? 'Creating…' : 'Create account'}
          </button>
          <button type="button" className="btn" onClick={onDone}>
            Cancel
          </button>
        </div>
      </div>
    </form>
  );
}

export function AccountsPage() {
  const [creating, setCreating] = useState(false);
  const accounts = useQuery({ queryKey: queryKeys.accounts, queryFn: accountsApi.list });

  return (
    <section aria-labelledby="accounts-title">
      <div className="page-header">
        <h1 id="accounts-title">Accounts</h1>
        {!creating && (
          <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
            Add account
          </button>
        )}
      </div>
      {creating && <CreateAccountForm onDone={() => setCreating(false)} />}
      {accounts.isPending && <p role="status">Loading accounts…</p>}
      <ProblemAlert error={accounts.error} />
      {accounts.data && accounts.data.length === 0 && !creating && (
        <div className="card">
          <p>No accounts yet. Add your bank account, card, cash or wallet to start tracking.</p>
        </div>
      )}
      {accounts.data && accounts.data.length > 0 && (
        <ul className="account-list">
          {accounts.data.map((account) => (
            <li key={account.id} className="card account-card">
              <div>
                <h2 className="account-name">{account.name}</h2>
                <p className="muted">
                  {accountTypeLabel(account.type)} · {account.currency}
                </p>
              </div>
              <div className="account-balance">
                <span className="muted small">Balance</span>
                {account.balanceAvailable ? (
                  <Money amount={account.balance} currency={account.currency} className="money-large" />
                ) : (
                  <span>Unavailable</span>
                )}
              </div>
              <p className="muted small">Added {formatInstant(account.createdAt)}</p>
              <Link to={`/transactions?accountId=${encodeURIComponent(account.id)}`}>
                View transactions<span className="visually-hidden"> for {account.name}</span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
