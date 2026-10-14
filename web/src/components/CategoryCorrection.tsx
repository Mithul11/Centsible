import { useMutation, useQueryClient } from '@tanstack/react-query';
import { CATEGORY_LIST_ID } from './CategoryOptions';
import { useId, useState, type FormEvent } from 'react';
import { queryKeys, transactionsApi } from '../api/endpoints';
import type { CorrectionResponse, TransactionResponse } from '../api/types';
import { ProblemAlert } from './ProblemAlert';

/**
 * Corrects a transaction's category. By default the API also creates a rule for the merchant so future
 * imports are categorised the same way; the user can opt out.
 */
export function CategoryCorrection({ txn, compact = false }: { txn: TransactionResponse; compact?: boolean }) {
  const queryClient = useQueryClient();
  const id = useId();
  const [category, setCategory] = useState(txn.category ?? '');
  const [createRule, setCreateRule] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<CorrectionResponse | null>(null);

  const correct = useMutation({
    mutationFn: () => transactionsApi.correctCategory(txn.id, { version: txn.version, category: category.trim(), createRule }),
    onSuccess: (res) => {
      setResult(res);
      void queryClient.invalidateQueries({ queryKey: queryKeys.transactions });
      if (res.rule) void queryClient.invalidateQueries({ queryKey: queryKeys.rules });
    },
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    setResult(null);
    if (!category.trim()) {
      setError('Enter a category.');
      return;
    }
    setError(null);
    correct.mutate();
  }

  const label = compact ? `Category for ${txn.description || 'transaction'}` : 'Category';
  return (
    <form className={compact ? 'inline-form' : 'stack'} onSubmit={onSubmit} noValidate>
      <div className="field">
        <label htmlFor={`${id}-cat`} className={compact ? 'visually-hidden' : undefined}>
          {label}
        </label>
        <input
          id={`${id}-cat`}
          list={CATEGORY_LIST_ID}
          value={category}
          maxLength={64}
          onChange={(e) => setCategory(e.target.value)}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${id}-err` : undefined}
        />
        {error && (
          <p id={`${id}-err`} className="field-error">
            {error}
          </p>
        )}
      </div>
      <label className="checkbox">
        <input type="checkbox" checked={createRule} onChange={(e) => setCreateRule(e.target.checked)} />
        Create a rule for this merchant
      </label>
      <button type="submit" className="btn" disabled={correct.isPending}>
        {correct.isPending ? 'Saving…' : 'Save category'}
      </button>
      <ProblemAlert error={correct.error} />
      {result && (
        <p className="alert alert-success" role="status">
          Category set to “{result.category}”.
          {result.rule ? ` Rule created: “${result.rule.pattern}” → ${result.rule.category}.` : ''}
        </p>
      )}
    </form>
  );
}
