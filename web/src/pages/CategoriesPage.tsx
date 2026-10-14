import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { queryKeys, rulesApi, transactionsApi } from '../api/endpoints';
import type { CreateRuleRequest, RuleMatchType, RuleResponse, TransactionFilter } from '../api/types';
import { CategoryCorrection } from '../components/CategoryCorrection';
import { CATEGORY_LIST_ID } from '../components/CategoryOptions';
import { SelectField, TextField } from '../components/Field';
import { Money } from '../components/Money';
import { Pagination } from '../components/Pagination';
import { ProblemAlert } from '../components/ProblemAlert';
import { mergeFieldErrors } from '../lib/problem';
import { formatInstant, formatLocalDate } from '../lib/dates';

function CreateRuleForm() {
  const queryClient = useQueryClient();
  const [matchType, setMatchType] = useState<RuleMatchType>('CONTAINS');
  const [pattern, setPattern] = useState('');
  const [category, setCategory] = useState('');
  const [priority, setPriority] = useState('');
  const [clientErrors, setErrors] = useState<Record<string, string>>({});

  const create = useMutation({
    mutationFn: (body: CreateRuleRequest) => rulesApi.create(body),
    onSuccess: () => {
      setPattern('');
      setCategory('');
      setPriority('');
      void queryClient.invalidateQueries({ queryKey: queryKeys.rules });
    },
  });
  const errors = mergeFieldErrors(clientErrors, create.error, { pattern: 'pattern', category: 'category', priority: 'priority' });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    if (!pattern.trim()) next.pattern = 'Enter the text to match.';
    if (!category.trim()) next.category = 'Enter a category.';
    if (priority.trim() && !/^\d{1,4}$/.test(priority.trim())) next.priority = 'Use a whole number from 0 to 1000.';
    const p = priority.trim() ? Number.parseInt(priority.trim(), 10) : undefined;
    if (p !== undefined && p > 1000) next.priority = 'Use a whole number from 0 to 1000.';
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    const body: CreateRuleRequest = { matchType, pattern: pattern.trim(), category: category.trim() };
    if (p !== undefined) body.priority = p;
    create.mutate(body);
  }

  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-labelledby="new-rule-title">
      <h2 id="new-rule-title" className="span-all">
        New rule
      </h2>
      <SelectField label="Match" value={matchType} onChange={(e) => setMatchType(e.target.value as RuleMatchType)}>
        <option value="CONTAINS">Description contains</option>
        <option value="REGEX">Regular expression</option>
      </SelectField>
      <TextField
        label="Pattern"
        value={pattern}
        onChange={(e) => setPattern(e.target.value)}
        error={errors.pattern}
        maxLength={200}
        hint="Case-insensitive, e.g. SWIGGY."
        autoComplete="off"
      />
      <TextField label="Category" list={CATEGORY_LIST_ID} value={category} onChange={(e) => setCategory(e.target.value)} error={errors.category} maxLength={64} />
      <TextField
        label="Priority (optional)"
        value={priority}
        onChange={(e) => setPriority(e.target.value)}
        error={errors.priority}
        inputMode="numeric"
        hint="0 to 1000. Higher priority rules win when several match."
      />
      <div className="span-all">
        <ProblemAlert error={create.error} inlineFields={['pattern', 'category', 'priority']} />
        <button type="submit" className="btn btn-primary" disabled={create.isPending}>
          {create.isPending ? 'Adding…' : 'Add rule'}
        </button>
      </div>
    </form>
  );
}

function RuleRow({ rule }: { rule: RuleResponse }) {
  const queryClient = useQueryClient();
  const remove = useMutation({
    mutationFn: () => rulesApi.remove(rule.id),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: queryKeys.rules }),
  });
  return (
    <tr>
      <td>
        <code className="untrusted-text">{rule.pattern}</code>
        <span className="muted small block">{rule.matchType === 'REGEX' ? 'Regular expression' : 'Contains'}</span>
      </td>
      <td>{rule.category}</td>
      <td className="num">{rule.priority}</td>
      <td>{rule.origin === 'CORRECTION' ? 'From a correction' : 'Added by you'}</td>
      <td className="nowrap">{formatInstant(rule.createdAt)}</td>
      <td>
        <button
          type="button"
          className="btn btn-danger-outline"
          disabled={remove.isPending}
          onClick={() => {
            if (window.confirm(`Delete the rule “${rule.pattern}” → ${rule.category}?`)) remove.mutate();
          }}
        >
          Delete<span className="visually-hidden"> rule {rule.pattern}</span>
        </button>
        <ProblemAlert error={remove.error} />
      </td>
    </tr>
  );
}

function RecentForReview() {
  const [page, setPage] = useState(0);
  const [onlyUncategorized, setOnlyUncategorized] = useState(true);
  const filter: TransactionFilter = { page, size: 10, uncategorized: onlyUncategorized || undefined };
  const txns = useQuery({
    queryKey: queryKeys.transactionSearch(filter),
    queryFn: () => transactionsApi.search(filter),
    placeholderData: keepPreviousData,
  });
  const reviewable = (txns.data?.content ?? []).filter((t) => t.kind === 'EXPENSE' || t.kind === 'INCOME');
  return (
    <div className="card">
      <h2>Review recent categories</h2>
      <p className="muted">
        Fix a category here. Keeping “Create a rule” ticked teaches Centsible to categorise this merchant the same way next time.
      </p>
      <label className="checkbox">
        <input
          type="checkbox"
          checked={onlyUncategorized}
          onChange={(e) => {
            setOnlyUncategorized(e.target.checked);
            setPage(0);
          }}
        />
        Only uncategorized
      </label>
      <ProblemAlert error={txns.error} />
      {txns.isPending && <p role="status">Loading…</p>}
      {txns.data && reviewable.length === 0 && (
        <p>{onlyUncategorized ? 'Everything is categorized.' : 'No expenses or income to review on this page.'}</p>
      )}
      <ul className="review-list">
        {reviewable.map((t) => (
          <li key={`${t.id}-${t.version}`} className="review-item">
            <div className="review-summary">
              <Link to={`/transactions/${encodeURIComponent(t.id)}`}>{t.description || '(no description)'}</Link>
              <span className="muted small">
                {formatLocalDate(t.date)} · <Money amount={t.amount} currency={t.currency} /> · {t.category ?? 'Uncategorized'}
              </span>
            </div>
            <CategoryCorrection txn={t} compact />
          </li>
        ))}
      </ul>
      {txns.data && (
        <Pagination page={txns.data.page} totalPages={txns.data.totalPages} totalElements={txns.data.totalElements} onPage={setPage} />
      )}
    </div>
  );
}

export function CategoriesPage() {
  const rules = useQuery({ queryKey: queryKeys.rules, queryFn: rulesApi.list });
  return (
    <section aria-labelledby="categories-title">
      <h1 id="categories-title">Categories</h1>
      <p className="muted">Your rules are applied first when transactions are imported. Corrections can create rules for you.</p>
      <CreateRuleForm />
      <div className="card">
        <h2>Your rules</h2>
        <ProblemAlert error={rules.error} />
        {rules.isPending && <p role="status">Loading rules…</p>}
        {rules.data && rules.data.length === 0 && <p>No rules yet.</p>}
        {rules.data && rules.data.length > 0 && (
          <div className="table-wrap" role="region" aria-label="Categorization rules" tabIndex={0}>
            <table>
              <thead>
                <tr>
                  <th scope="col">Pattern</th>
                  <th scope="col">Category</th>
                  <th scope="col" className="num">
                    Priority
                  </th>
                  <th scope="col">Origin</th>
                  <th scope="col">Created</th>
                  <th scope="col">
                    <span className="visually-hidden">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {rules.data.map((rule) => (
                  <RuleRow key={rule.id} rule={rule} />
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
      <RecentForReview />
    </section>
  );
}
