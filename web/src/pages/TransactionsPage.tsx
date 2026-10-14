import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { accountsApi, queryKeys, transactionsApi } from '../api/endpoints';
import type { AccountResponse, TransactionFilter, TransactionResponse } from '../api/types';
import { CATEGORY_LIST_ID } from '../components/CategoryOptions';
import { AmountField, SelectField, TextField } from '../components/Field';
import { Money } from '../components/Money';
import { Pagination } from '../components/Pagination';
import { ProblemAlert } from '../components/ProblemAlert';
import { formatLocalDate } from '../lib/dates';
import { kindLabel, sourceLabel } from '../lib/labels';
import { LEDGER_AMOUNT, normalizeAmountInput, validateAmount } from '../lib/money';
import { RecordTransactionForm } from './RecordTransactionForm';

const PAGE_SIZES = [20, 50, 100];

function readFilter(params: URLSearchParams): TransactionFilter {
  const page = Number.parseInt(params.get('page') ?? '0', 10);
  const size = Number.parseInt(params.get('size') ?? '20', 10);
  const get = (key: string) => params.get(key) || undefined;
  return {
    from: get('from'),
    to: get('to'),
    category: get('category'),
    accountId: get('accountId'),
    minAmount: get('minAmount'),
    maxAmount: get('maxAmount'),
    q: get('q'),
    uncategorized: params.get('uncategorized') === 'true' ? true : undefined,
    page: Number.isNaN(page) || page < 0 ? 0 : page,
    size: PAGE_SIZES.includes(size) ? size : 20,
  };
}

function FilterForm({ filter, accounts, onApply }: { filter: TransactionFilter; accounts: AccountResponse[]; onApply: (f: TransactionFilter) => void }) {
  const [from, setFrom] = useState(filter.from ?? '');
  const [to, setTo] = useState(filter.to ?? '');
  const [category, setCategory] = useState(filter.category ?? '');
  const [accountId, setAccountId] = useState(filter.accountId ?? '');
  const [minAmount, setMinAmount] = useState(filter.minAmount ?? '');
  const [maxAmount, setMaxAmount] = useState(filter.maxAmount ?? '');
  const [q, setQ] = useState(filter.q ?? '');
  const [uncategorized, setUncategorized] = useState(filter.uncategorized ?? false);
  const [size, setSize] = useState(String(filter.size));
  const [errors, setErrors] = useState<Record<string, string>>({});

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    const minError = validateAmount(minAmount, LEDGER_AMOUNT);
    const maxError = validateAmount(maxAmount, LEDGER_AMOUNT);
    if (minError) next.minAmount = minError;
    if (maxError) next.maxAmount = maxError;
    if (from && to && from > to) next.to = 'The end date is before the start date.';
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    onApply({
      from: from || undefined,
      to: to || undefined,
      category: uncategorized ? undefined : category.trim() || undefined,
      accountId: accountId || undefined,
      minAmount: normalizeAmountInput(minAmount) || undefined,
      maxAmount: normalizeAmountInput(maxAmount) || undefined,
      q: q.trim() || undefined,
      uncategorized: uncategorized || undefined,
      page: 0,
      size: Number.parseInt(size, 10),
    });
  }

  function clear() {
    setFrom('');
    setTo('');
    setCategory('');
    setAccountId('');
    setMinAmount('');
    setMaxAmount('');
    setQ('');
    setUncategorized(false);
    setErrors({});
    onApply({ page: 0, size: filter.size });
  }

  return (
    <form className="card filter-grid" onSubmit={onSubmit} noValidate aria-label="Filter transactions">
      <TextField
        label="Search descriptions"
        type="search"
        value={q}
        onChange={(e) => setQ(e.target.value)}
        maxLength={100}
        autoComplete="off"
      />
      <TextField label="From" type="date" value={from} onChange={(e) => setFrom(e.target.value)} />
      <TextField label="To" type="date" value={to} onChange={(e) => setTo(e.target.value)} error={errors.to} />
      <SelectField label="Account" value={accountId} onChange={(e) => setAccountId(e.target.value)}>
        <option value="">All accounts</option>
        {accounts.map((a) => (
          <option key={a.id} value={a.id}>
            {a.name}
          </option>
        ))}
      </SelectField>
      <TextField
        label="Category"
        value={category}
        onChange={(e) => setCategory(e.target.value)}
        maxLength={64}
        list={CATEGORY_LIST_ID}
        disabled={uncategorized}
      />
      <label className="checkbox">
        <input type="checkbox" checked={uncategorized} onChange={(e) => setUncategorized(e.target.checked)} />
        Only uncategorized
      </label>
      <AmountField label="Min amount" value={minAmount} onChange={(e) => setMinAmount(e.target.value)} error={errors.minAmount} placeholder="" />
      <AmountField label="Max amount" value={maxAmount} onChange={(e) => setMaxAmount(e.target.value)} error={errors.maxAmount} placeholder="" />
      <SelectField label="Per page" value={size} onChange={(e) => setSize(e.target.value)}>
        {PAGE_SIZES.map((s) => (
          <option key={s} value={s}>
            {s}
          </option>
        ))}
      </SelectField>
      <div className="button-row filter-actions">
        <button type="submit" className="btn btn-primary">
          Apply filters
        </button>
        <button type="button" className="btn" onClick={clear}>
          Clear
        </button>
      </div>
    </form>
  );
}

function StatusBadges({ txn }: { txn: TransactionResponse }) {
  return (
    <>
      {txn.reversesTransactionId && <span className="badge">Reversal</span>}
      {txn.reversedByTransactionId && <span className="badge badge-warn">Reversed</span>}
    </>
  );
}

export function TransactionsPage() {
  const [params, setParams] = useSearchParams();
  const [adding, setAdding] = useState(false);
  const filter = readFilter(params);
  const accounts = useQuery({ queryKey: queryKeys.accounts, queryFn: accountsApi.list });
  const txns = useQuery({
    queryKey: queryKeys.transactionSearch(filter),
    queryFn: () => transactionsApi.search(filter),
    placeholderData: keepPreviousData,
  });
  const accountName = (id: string | null) => (id ? (accounts.data?.find((a) => a.id === id)?.name ?? 'Unknown account') : '');

  function apply(next: TransactionFilter) {
    const out = new URLSearchParams();
    for (const [key, value] of Object.entries(next)) {
      if (value === undefined || value === '' || value === false) continue;
      if (key === 'page' && value === 0) continue;
      if (key === 'size' && value === 20) continue;
      out.set(key, String(value));
    }
    setParams(out);
  }

  const accountList = accounts.data ?? [];
  // Remount the filter form when the URL changes so its fields reflect the applied filter.
  const filterKey = params.toString();

  return (
    <section aria-labelledby="txn-title">
      <div className="page-header">
        <h1 id="txn-title">Transactions</h1>
        {!adding && (
          <button type="button" className="btn btn-primary" onClick={() => setAdding(true)} disabled={accountList.length === 0}>
            Add transaction
          </button>
        )}
      </div>
      {accounts.data && accountList.length === 0 && (
        <p className="alert alert-info">
          Add an account first on the <Link to="/accounts">Accounts</Link> page.
        </p>
      )}
      {adding && accountList.length > 0 && <RecordTransactionForm accounts={accountList} onDone={() => setAdding(false)} />}
      <FilterForm key={filterKey} filter={filter} accounts={accountList} onApply={apply} />
      <ProblemAlert error={accounts.error ?? txns.error} />
      {txns.isPending && <p role="status">Loading transactions…</p>}
      {txns.data && (
        <>
          <div className="table-wrap" role="region" aria-label="Transactions" tabIndex={0}>
            <table>
              <caption className="visually-hidden">Transactions, newest first</caption>
              <thead>
                <tr>
                  <th scope="col">Date</th>
                  <th scope="col">Description</th>
                  <th scope="col">Category</th>
                  <th scope="col">Account</th>
                  <th scope="col">Type</th>
                  <th scope="col">Source</th>
                  <th scope="col" className="num">
                    Amount
                  </th>
                </tr>
              </thead>
              <tbody>
                {txns.data.content.length === 0 && (
                  <tr>
                    <td colSpan={7}>No transactions match these filters.</td>
                  </tr>
                )}
                {txns.data.content.map((t) => (
                  <tr key={t.id}>
                    <td className="nowrap">{formatLocalDate(t.date)}</td>
                    <td>
                      <Link to={`/transactions/${encodeURIComponent(t.id)}`}>{t.description || '(no description)'}</Link>{' '}
                      <StatusBadges txn={t} />
                    </td>
                    <td>{t.category ?? <span className="muted">Uncategorized</span>}</td>
                    <td>
                      {accountName(t.accountId)}
                      {t.toAccountId && <> → {accountName(t.toAccountId)}</>}
                    </td>
                    <td>{kindLabel(t.kind)}</td>
                    <td>{sourceLabel(t.source)}</td>
                    <td className={`num ${t.kind === 'EXPENSE' ? 'amount-out' : t.kind === 'INCOME' ? 'amount-in' : ''}`}>
                      <Money amount={t.amount} currency={t.currency} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pagination
            page={txns.data.page}
            totalPages={txns.data.totalPages}
            totalElements={txns.data.totalElements}
            onPage={(page) => apply({ ...filter, page })}
          />
        </>
      )}
    </section>
  );
}
