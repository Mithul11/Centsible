import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { queryKeys, transactionsApi } from '../api/endpoints';
import { RECORDABLE_KINDS, type AccountResponse, type RecordTransactionRequest, type TransactionKind } from '../api/types';
import { CATEGORY_LIST_ID } from '../components/CategoryOptions';
import { AmountField, SelectField, TextField } from '../components/Field';
import { ProblemAlert } from '../components/ProblemAlert';
import { mergeFieldErrors } from '../lib/problem';
import { todayInIndia } from '../lib/dates';
import { kindLabel } from '../lib/labels';
import { LEDGER_AMOUNT, normalizeAmountInput, validateAmount } from '../lib/money';
import { parseTags } from '../lib/tags';
import { useActionKey } from '../lib/useActionKey';

/** Add an expense, income or transfer between the user's own accounts. */
export function RecordTransactionForm({ accounts, onDone }: { accounts: AccountResponse[]; onDone: () => void }) {
  const queryClient = useQueryClient();
  const actionKey = useActionKey();
  const [kind, setKind] = useState<TransactionKind>('EXPENSE');
  const [accountId, setAccountId] = useState(accounts[0]?.id ?? '');
  const [toAccountId, setToAccountId] = useState('');
  const [amount, setAmount] = useState('');
  const [date, setDate] = useState(todayInIndia());
  const [description, setDescription] = useState('');
  const [category, setCategory] = useState('');
  const [tags, setTags] = useState('');
  const [clientErrors, setErrors] = useState<Record<string, string>>({});
  const [saved, setSaved] = useState<string | null>(null);

  const record = useMutation({
    mutationFn: (body: RecordTransactionRequest) => transactionsApi.record(body, actionKey.keyFor(body)),
    onSuccess: (result) => {
      actionKey.complete();
      setSaved(result.replayed ? 'This transaction was already saved.' : 'Transaction saved.');
      setAmount('');
      setDescription('');
      setCategory('');
      setTags('');
      void queryClient.invalidateQueries({ queryKey: queryKeys.transactions });
      void queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
    },
  });
  const errors = mergeFieldErrors(clientErrors, record.error, { accountId: 'accountId', toAccountId: 'toAccountId', amount: 'amount', date: 'date' });

  const account = accounts.find((a) => a.id === accountId);

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    setSaved(null);
    const next: Record<string, string> = {};
    if (!account) next.accountId = 'Choose an account.';
    if (kind === 'TRANSFER') {
      if (!toAccountId) next.toAccountId = 'Choose the destination account.';
      else if (toAccountId === accountId) next.toAccountId = 'Choose a different account.';
    }
    const amountError = validateAmount(amount, LEDGER_AMOUNT, { required: true, positive: true });
    if (amountError) next.amount = amountError;
    if (!date) next.date = 'Choose a date.';
    setErrors(next);
    if (Object.keys(next).length > 0 || !account) return;
    const body: RecordTransactionRequest = {
      kind,
      accountId,
      amount: normalizeAmountInput(amount),
      currency: account.currency,
      date,
    };
    if (kind === 'TRANSFER') body.toAccountId = toAccountId;
    if (description.trim()) body.description = description.trim();
    if (kind !== 'TRANSFER' && category.trim()) body.category = category.trim();
    const tagList = parseTags(tags);
    if (tagList.length > 0) body.tags = tagList;
    record.mutate(body);
  }

  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-labelledby="record-title">
      <h2 id="record-title" className="span-all">
        Add a transaction
      </h2>
      <fieldset className="span-all segmented">
        <legend>Type</legend>
        {RECORDABLE_KINDS.map((k) => (
          <label key={k} className="segmented-option">
            <input type="radio" name="kind" value={k} checked={kind === k} onChange={() => setKind(k)} />
            {kindLabel(k)}
          </label>
        ))}
      </fieldset>
      <SelectField
        label={kind === 'TRANSFER' ? 'From account' : 'Account'}
        value={accountId}
        onChange={(e) => setAccountId(e.target.value)}
        error={errors.accountId}
      >
        {accounts.map((a) => (
          <option key={a.id} value={a.id}>
            {a.name} ({a.currency})
          </option>
        ))}
      </SelectField>
      {kind === 'TRANSFER' && (
        <SelectField label="To account" value={toAccountId} onChange={(e) => setToAccountId(e.target.value)} error={errors.toAccountId}>
          <option value="">Choose…</option>
          {accounts
            .filter((a) => a.id !== accountId)
            .map((a) => (
              <option key={a.id} value={a.id}>
                {a.name} ({a.currency})
              </option>
            ))}
        </SelectField>
      )}
      <AmountField
        label={`Amount${account ? ` (${account.currency})` : ''}`}
        value={amount}
        onChange={(e) => setAmount(e.target.value)}
        error={errors.amount}
        required
      />
      <TextField label="Date" type="date" value={date} onChange={(e) => setDate(e.target.value)} error={errors.date} required />
      <TextField label="Description" value={description} onChange={(e) => setDescription(e.target.value)} maxLength={500} />
      {kind !== 'TRANSFER' && (
        <TextField label="Category" list={CATEGORY_LIST_ID} value={category} onChange={(e) => setCategory(e.target.value)} maxLength={64} hint="Leave blank to apply your rules." />
      )}
      <TextField label="Tags" value={tags} onChange={(e) => setTags(e.target.value)} hint="Comma separated, e.g. work, trip." />
      <div className="span-all">
        <ProblemAlert error={record.error} inlineFields={['accountId', 'toAccountId', 'amount', 'date']} />
        {saved && (
          <p className="alert alert-success" role="status">
            {saved}
          </p>
        )}
        <div className="button-row">
          <button type="submit" className="btn btn-primary" disabled={record.isPending}>
            {record.isPending ? 'Saving…' : 'Save transaction'}
          </button>
          <button type="button" className="btn" onClick={onDone}>
            Close
          </button>
        </div>
      </div>
    </form>
  );
}
