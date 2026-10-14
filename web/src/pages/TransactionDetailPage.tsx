import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { accountsApi, queryKeys, transactionsApi } from '../api/endpoints';
import type { ReverseTransactionRequest, SplitRequest, TransactionResponse, UpdateTransactionDetailsRequest } from '../api/types';
import { CategoryCorrection } from '../components/CategoryCorrection';
import { CATEGORY_LIST_ID } from '../components/CategoryOptions';
import { AmountField, TextField } from '../components/Field';
import { Money } from '../components/Money';
import { ProblemAlert } from '../components/ProblemAlert';
import { formatInstant, formatLocalDate, todayInIndia } from '../lib/dates';
import { kindLabel, sourceLabel } from '../lib/labels';
import { LEDGER_AMOUNT, normalizeAmountInput, validateAmount } from '../lib/money';
import { parseTags } from '../lib/tags';
import { useActionKey } from '../lib/useActionKey';

interface SplitDraft {
  key: number;
  amount: string;
  category: string;
  note: string;
}

let splitKeySeq = 0;

function EditDetailsForm({ txn, onDone }: { txn: TransactionResponse; onDone: () => void }) {
  const queryClient = useQueryClient();
  const [description, setDescription] = useState(txn.description ?? '');
  const [category, setCategory] = useState(txn.category ?? '');
  const [tags, setTags] = useState((txn.tags ?? []).join(', '));
  const [splits, setSplits] = useState<SplitDraft[]>(
    (txn.splits ?? []).map((s) => ({ key: ++splitKeySeq, amount: s.amount, category: s.category ?? '', note: s.note ?? '' })),
  );
  const [errors, setErrors] = useState<Record<string, string>>({});
  const allowsSplits = txn.kind === 'EXPENSE' || txn.kind === 'INCOME';

  const update = useMutation({
    mutationFn: (body: UpdateTransactionDetailsRequest) => transactionsApi.updateDetails(txn.id, body),
    onSuccess: (updated) => {
      queryClient.setQueryData(queryKeys.transaction(txn.id), updated);
      void queryClient.invalidateQueries({ queryKey: queryKeys.transactions });
      onDone();
    },
  });

  function setSplit(key: number, patch: Partial<SplitDraft>) {
    setSplits((list) => list.map((s) => (s.key === key ? { ...s, ...patch } : s)));
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    splits.forEach((s, i) => {
      const err = validateAmount(s.amount, LEDGER_AMOUNT, { required: true, positive: true });
      if (err) next[`split-${s.key}`] = `Split ${i + 1}: ${err}`;
    });
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    const body: UpdateTransactionDetailsRequest = {
      version: txn.version,
      currency: txn.currency,
      description: description.trim() || null,
      category: category.trim() || null,
      tags: parseTags(tags),
      splits: splits.map(
        (s): SplitRequest => ({ amount: normalizeAmountInput(s.amount), category: s.category.trim() || null, note: s.note.trim() || null }),
      ),
    };
    update.mutate(body);
  }

  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-labelledby="edit-title">
      <h2 id="edit-title" className="span-all">
        Edit details
      </h2>
      <TextField label="Description" value={description} onChange={(e) => setDescription(e.target.value)} maxLength={500} />
      <TextField label="Category" list={CATEGORY_LIST_ID} value={category} onChange={(e) => setCategory(e.target.value)} maxLength={64} />
      <TextField label="Tags" value={tags} onChange={(e) => setTags(e.target.value)} hint="Comma separated." />
      {allowsSplits && (
        <fieldset className="span-all">
          <legend>Split by category</legend>
          <p className="field-hint">Split amounts must add up to the transaction amount; the server checks this.</p>
          {splits.map((s, i) => (
            <div key={s.key} className="split-row">
              <AmountField
                label={`Split ${i + 1} amount`}
                value={s.amount}
                onChange={(e) => setSplit(s.key, { amount: e.target.value })}
                error={errors[`split-${s.key}`]}
              />
              <TextField label={`Split ${i + 1} category`} value={s.category} onChange={(e) => setSplit(s.key, { category: e.target.value })} maxLength={64} />
              <TextField label={`Split ${i + 1} note`} value={s.note} onChange={(e) => setSplit(s.key, { note: e.target.value })} maxLength={200} />
              <button type="button" className="btn btn-danger-outline" onClick={() => setSplits((list) => list.filter((x) => x.key !== s.key))}>
                Remove split {i + 1}
              </button>
            </div>
          ))}
          <button
            type="button"
            className="btn"
            onClick={() => setSplits((list) => [...list, { key: ++splitKeySeq, amount: '', category: '', note: '' }])}
          >
            Add split
          </button>
        </fieldset>
      )}
      <div className="span-all">
        <ProblemAlert error={update.error} />
        <div className="button-row">
          <button type="submit" className="btn btn-primary" disabled={update.isPending}>
            {update.isPending ? 'Saving…' : 'Save details'}
          </button>
          <button type="button" className="btn" onClick={onDone}>
            Cancel
          </button>
        </div>
      </div>
    </form>
  );
}

function ReverseForm({ txn, onDone }: { txn: TransactionResponse; onDone: () => void }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const actionKey = useActionKey();
  const [date, setDate] = useState(todayInIndia());
  const [reason, setReason] = useState('');

  const reverse = useMutation({
    mutationFn: (body: ReverseTransactionRequest) => transactionsApi.reverse(txn.id, body, actionKey.keyFor(body)),
    onSuccess: (result) => {
      actionKey.complete();
      void queryClient.invalidateQueries({ queryKey: queryKeys.transactions });
      void queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
      void navigate(`/transactions/${encodeURIComponent(result.data.id)}`);
    },
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const body: ReverseTransactionRequest = {};
    if (date) body.date = date;
    if (reason.trim()) body.reason = reason.trim();
    reverse.mutate(body);
  }

  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-labelledby="reverse-title">
      <h2 id="reverse-title" className="span-all">
        Reverse this transaction
      </h2>
      <p className="span-all">
        Reversing posts a new, opposite transaction. The original stays in your history and nothing is deleted.
      </p>
      <TextField label="Reversal date" type="date" value={date} onChange={(e) => setDate(e.target.value)} />
      <TextField label="Reason (optional)" value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} />
      <div className="span-all">
        <ProblemAlert error={reverse.error} />
        <div className="button-row">
          <button type="submit" className="btn btn-danger" disabled={reverse.isPending}>
            {reverse.isPending ? 'Reversing…' : 'Confirm reversal'}
          </button>
          <button type="button" className="btn" onClick={onDone}>
            Cancel
          </button>
        </div>
      </div>
    </form>
  );
}

export function TransactionDetailPage() {
  const { id = '' } = useParams();
  const [mode, setMode] = useState<'view' | 'edit' | 'reverse'>('view');
  const txn = useQuery({ queryKey: queryKeys.transaction(id), queryFn: () => transactionsApi.get(id), enabled: id !== '' });
  const accounts = useQuery({ queryKey: queryKeys.accounts, queryFn: accountsApi.list });
  const accountName = (accountId: string | null) =>
    accountId ? (accounts.data?.find((a) => a.id === accountId)?.name ?? 'Unknown account') : '—';

  return (
    <section aria-labelledby="detail-title">
      <p>
        <Link to="/transactions">← All transactions</Link>
      </p>
      <h1 id="detail-title">Transaction</h1>
      {txn.isPending && <p role="status">Loading…</p>}
      <ProblemAlert error={txn.error} />
      {txn.data && (
        <>
          <div className="card">
            <p className="detail-amount">
              <Money amount={txn.data.amount} currency={txn.data.currency} className="money-large" />{' '}
              <span className="badge">{kindLabel(txn.data.kind)}</span>
            </p>
            <dl className="detail-list">
              <dt>Description</dt>
              <dd>{txn.data.description || '—'}</dd>
              <dt>Date</dt>
              <dd>{formatLocalDate(txn.data.date)}</dd>
              <dt>{txn.data.toAccountId ? 'From account' : 'Account'}</dt>
              <dd>{accountName(txn.data.accountId)}</dd>
              {txn.data.toAccountId && (
                <>
                  <dt>To account</dt>
                  <dd>{accountName(txn.data.toAccountId)}</dd>
                </>
              )}
              <dt>Category</dt>
              <dd>{txn.data.category ?? 'Uncategorized'}</dd>
              <dt>Tags</dt>
              <dd>{txn.data.tags && txn.data.tags.length > 0 ? txn.data.tags.join(', ') : '—'}</dd>
              <dt>Source</dt>
              <dd>{sourceLabel(txn.data.source)}</dd>
              <dt>Recorded</dt>
              <dd>{formatInstant(txn.data.createdAt)}</dd>
              <dt>Last updated</dt>
              <dd>{formatInstant(txn.data.updatedAt)}</dd>
              {txn.data.reversesTransactionId && (
                <>
                  <dt>Reverses</dt>
                  <dd>
                    <Link to={`/transactions/${encodeURIComponent(txn.data.reversesTransactionId)}`}>Original transaction</Link>
                  </dd>
                </>
              )}
              {txn.data.reversedByTransactionId && (
                <>
                  <dt>Reversed by</dt>
                  <dd>
                    <Link to={`/transactions/${encodeURIComponent(txn.data.reversedByTransactionId)}`}>Reversing transaction</Link>
                  </dd>
                </>
              )}
            </dl>
            {txn.data.splits && txn.data.splits.length > 0 && (
              <div className="table-wrap" role="region" aria-label="Splits" tabIndex={0}>
                <table>
                  <caption>Splits</caption>
                  <thead>
                    <tr>
                      <th scope="col">Category</th>
                      <th scope="col">Note</th>
                      <th scope="col" className="num">
                        Amount
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {txn.data.splits.map((s, i) => (
                      <tr key={i}>
                        <td>{s.category ?? '—'}</td>
                        <td>{s.note ?? '—'}</td>
                        <td className="num">
                          <Money amount={s.amount} currency={txn.data.currency} />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            {mode === 'view' && (
              <div className="button-row">
                <button type="button" className="btn" onClick={() => setMode('edit')}>
                  Edit details
                </button>
                {!txn.data.reversedByTransactionId && !txn.data.reversesTransactionId && (
                  <button type="button" className="btn btn-danger-outline" onClick={() => setMode('reverse')}>
                    Reverse…
                  </button>
                )}
              </div>
            )}
          </div>
          {mode === 'edit' && <EditDetailsForm key={txn.data.version} txn={txn.data} onDone={() => setMode('view')} />}
          {mode === 'reverse' && <ReverseForm txn={txn.data} onDone={() => setMode('view')} />}
          {mode === 'view' && txn.data.kind !== 'TRANSFER' && (
            <div className="card">
              <h2>Correct the category</h2>
              <CategoryCorrection key={txn.data.id} txn={txn.data} />
            </div>
          )}
        </>
      )}
    </section>
  );
}
