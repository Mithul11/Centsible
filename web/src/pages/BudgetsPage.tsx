import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { budgetsApi, goalsApi, queryKeys } from '../api/endpoints';
import type { BudgetResponse, ContributionRequest, GoalResponse } from '../api/types';
import { CATEGORY_LIST_ID } from '../components/CategoryOptions';
import { AmountField, TextField } from '../components/Field';
import { Money } from '../components/Money';
import { MonthPicker } from '../components/MonthPicker';
import { ProblemAlert } from '../components/ProblemAlert';
import { ProgressBar } from '../components/ProgressBar';
import { StatusBadge } from '../components/StatusBadge';
import { formatInstant, formatLocalDate, todayInIndia } from '../lib/dates';
import { LEDGER_AMOUNT, normalizeAmountInput, SIGNED_LEDGER_AMOUNT, validateAmount } from '../lib/money';
import { mergeFieldErrors } from '../lib/problem';
import { budgetAlertInfo, currentMonthInIndia, formatMonth, goalStatusInfo } from '../lib/planning';
import { useActionKey } from '../lib/useActionKey';

/** Refreshes everything that depends on budgets and goals (including safe to spend on Home). */
function useInvalidatePlanning() {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.budgets });
    void queryClient.invalidateQueries({ queryKey: queryKeys.goals });
    void queryClient.invalidateQueries({ queryKey: queryKeys.safeToSpend });
  };
}

// ---------------------------------------------------------------- budgets

const BUDGET_FIELDS = { category: 'category', amount: 'amount' } as const;
const GOAL_FIELDS = { name: 'name', target: 'targetAmount', date: 'targetDate' } as const;

function BudgetForm({ month, budget, onDone }: { month: string; budget?: BudgetResponse; onDone: () => void }) {
  const invalidate = useInvalidatePlanning();
  const [category, setCategory] = useState(budget?.category ?? '');
  const [amount, setAmount] = useState(budget?.budgeted ?? '');
  const [fixedCost, setFixedCost] = useState(budget?.fixedCost ?? false);
  const [clientErrors, setErrors] = useState<Record<string, string>>({});

  const save = useMutation({
    mutationFn: (value: string) =>
      budget
        ? budgetsApi.update(budget.id, { expectedVersion: budget.version, amount: value, fixedCost })
        : budgetsApi.create({ category: category.trim(), month, amount: value, fixedCost }),
    onSuccess: () => {
      invalidate();
      onDone();
    },
  });
  const errors = mergeFieldErrors(clientErrors, save.error, BUDGET_FIELDS);

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    if (!budget && !category.trim()) next.category = 'Enter a category.';
    const amountError = validateAmount(amount, LEDGER_AMOUNT, { required: true });
    if (amountError) next.amount = amountError;
    setErrors(next);
    if (Object.keys(next).length === 0) save.mutate(normalizeAmountInput(amount));
  }

  const title = budget ? `Edit ${budget.category} budget` : `New budget for ${formatMonth(month)}`;
  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-label={title}>
      <h3 className="span-all">{title}</h3>
      {!budget && (
        <TextField
          label="Category"
          list={CATEGORY_LIST_ID}
          value={category}
          onChange={(e) => setCategory(e.target.value)}
          error={errors.category}
          maxLength={64}
          hint="Use the same category name as your transactions, e.g. Groceries."
          required
        />
      )}
      <AmountField label="Monthly budget" value={amount} onChange={(e) => setAmount(e.target.value)} error={errors.amount} required />
      <label className="checkbox span-all">
        <input type="checkbox" checked={fixedCost} onChange={(e) => setFixedCost(e.target.checked)} />
        Fixed cost (rent, fees). The unspent part is reserved in safe to spend.
      </label>
      <div className="span-all">
        <ProblemAlert error={save.error} inlineFields={Object.values(BUDGET_FIELDS)} />
        <div className="button-row">
          <button type="submit" className="btn btn-primary" disabled={save.isPending}>
            {save.isPending ? 'Saving…' : 'Save budget'}
          </button>
          <button type="button" className="btn" onClick={onDone}>
            Cancel
          </button>
        </div>
      </div>
    </form>
  );
}

function BudgetItem({ budget, month }: { budget: BudgetResponse; month: string }) {
  const invalidate = useInvalidatePlanning();
  const [editing, setEditing] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const remove = useMutation({ mutationFn: () => budgetsApi.remove(budget.id), onSuccess: invalidate });
  const info = budgetAlertInfo(budget.alert);
  const c = budget.currency;

  if (editing) return <BudgetForm month={month} budget={budget} onDone={() => setEditing(false)} />;
  return (
    <li className="card budget-card">
      <div className="row-between">
        <h3>
          {budget.category}
          {budget.fixedCost && <span className="badge badge-tone-neutral badge-gap">Fixed cost</span>}
        </h3>
        <StatusBadge info={info} />
      </div>
      <ProgressBar percent={budget.percentUsed} tone={info.tone} label="used" />
      {budget.alert !== 'NONE' && (
        <p className={info.tone === 'danger' ? 'text-error' : 'text-warn'} role="note">
          {info.description}
        </p>
      )}
      <dl className="detail-list">
        <dt>Budgeted</dt>
        <dd>
          <Money amount={budget.budgeted} currency={c} />
        </dd>
        <dt>Spent</dt>
        <dd>
          <Money amount={budget.spent} currency={c} />
        </dd>
        <dt>Remaining</dt>
        <dd>
          <Money amount={budget.remaining} currency={c} />
        </dd>
      </dl>
      <ProblemAlert error={remove.error} />
      <div className="button-row">
        <button type="button" className="btn" onClick={() => setEditing(true)}>
          Edit<span className="visually-hidden"> {budget.category} budget</span>
        </button>
        {confirmDelete ? (
          <>
            <button type="button" className="btn btn-danger" onClick={() => remove.mutate()} disabled={remove.isPending}>
              {remove.isPending ? 'Deleting…' : `Confirm delete ${budget.category}`}
            </button>
            <button type="button" className="btn" onClick={() => setConfirmDelete(false)}>
              Keep
            </button>
          </>
        ) : (
          <button type="button" className="btn btn-danger-outline" onClick={() => setConfirmDelete(true)}>
            Delete<span className="visually-hidden"> {budget.category} budget</span>
          </button>
        )}
      </div>
    </li>
  );
}

function BudgetsSection() {
  const [month, setMonth] = useState(currentMonthInIndia);
  const [creating, setCreating] = useState(false);
  const budgets = useQuery({ queryKey: queryKeys.budgetMonth(month), queryFn: () => budgetsApi.list(month) });

  return (
    <section aria-labelledby="budgets-title">
      <div className="page-header">
        <h2 id="budgets-title">Budgets for {formatMonth(month)}</h2>
        {!creating && (
          <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
            Add budget
          </button>
        )}
      </div>
      <MonthPicker month={month} onChange={setMonth} />
      {creating && <BudgetForm month={month} onDone={() => setCreating(false)} />}
      {budgets.isPending && <p role="status">Loading budgets…</p>}
      <ProblemAlert error={budgets.error} />
      {budgets.data?.length === 0 && !creating && (
        <div className="card">
          <p>No budgets for {formatMonth(month)} yet.</p>
        </div>
      )}
      {budgets.data && budgets.data.length > 0 && (
        <ul className="card-grid">
          {budgets.data.map((b) => (
            <BudgetItem key={b.id} budget={b} month={month} />
          ))}
        </ul>
      )}
    </section>
  );
}

// ---------------------------------------------------------------- goals

function GoalForm({ goal, onDone }: { goal?: GoalResponse; onDone: () => void }) {
  const invalidate = useInvalidatePlanning();
  const [name, setName] = useState(goal?.name ?? '');
  const [target, setTarget] = useState(goal?.targetAmount ?? '');
  const [date, setDate] = useState(goal?.targetDate ?? '');
  const [clientErrors, setErrors] = useState<Record<string, string>>({});

  const save = useMutation({
    mutationFn: (targetAmount: string) =>
      goal
        ? goalsApi.update(goal.id, { expectedVersion: goal.version, name: name.trim(), targetAmount, targetDate: date })
        : goalsApi.create({ name: name.trim(), targetAmount, targetDate: date }),
    onSuccess: () => {
      invalidate();
      onDone();
    },
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    if (!name.trim()) next.name = 'Enter a name.';
    const amountError = validateAmount(target, LEDGER_AMOUNT, { required: true, positive: true });
    if (amountError) next.target = amountError;
    if (!date) next.date = 'Choose a target date.';
    setErrors(next);
    if (Object.keys(next).length === 0) save.mutate(normalizeAmountInput(target));
  }

  const errors = mergeFieldErrors(clientErrors, save.error, GOAL_FIELDS);
  const title = goal ? `Edit goal ${goal.name}` : 'New savings goal';
  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-label={title}>
      <h3 className="span-all">{title}</h3>
      <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} error={errors.name} maxLength={100} required />
      <AmountField label="Target amount" value={target} onChange={(e) => setTarget(e.target.value)} error={errors.target} required />
      <TextField label="Target date" type="date" value={date} onChange={(e) => setDate(e.target.value)} error={errors.date} required />
      <div className="span-all">
        <ProblemAlert error={save.error} inlineFields={Object.values(GOAL_FIELDS)} />
        <div className="button-row">
          <button type="submit" className="btn btn-primary" disabled={save.isPending}>
            {save.isPending ? 'Saving…' : 'Save goal'}
          </button>
          <button type="button" className="btn" onClick={onDone}>
            Cancel
          </button>
        </div>
      </div>
    </form>
  );
}

function ContributionForm({ goal, onDone }: { goal: GoalResponse; onDone: () => void }) {
  const invalidate = useInvalidatePlanning();
  const queryClient = useQueryClient();
  const actionKey = useActionKey();
  const [amount, setAmount] = useState('');
  const [date, setDate] = useState(todayInIndia());
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);

  const add = useMutation({
    // The same key is reused while the same contribution is retried, so a retry never records it twice.
    mutationFn: (body: ContributionRequest) => goalsApi.contribute(goal.id, body, actionKey.keyFor(body)),
    onSuccess: () => {
      actionKey.complete();
      invalidate();
      void queryClient.invalidateQueries({ queryKey: queryKeys.goalContributions(goal.id) });
      onDone();
    },
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const amountError = validateAmount(amount, SIGNED_LEDGER_AMOUNT, { required: true, positive: true });
    setError(amountError);
    if (amountError) return;
    const body: ContributionRequest = { amount: normalizeAmountInput(amount), date: date || undefined };
    if (note.trim()) body.note = note.trim();
    add.mutate(body);
  }

  return (
    <form className="form-grid nested-form" onSubmit={onSubmit} noValidate aria-label={`Add contribution to ${goal.name}`}>
      <AmountField
        label="Amount"
        value={amount}
        onChange={(e) => setAmount(e.target.value)}
        error={error}
        hint="Use a minus sign to record a withdrawal, e.g. -2000."
        required
      />
      <TextField label="Date" type="date" value={date} onChange={(e) => setDate(e.target.value)} />
      <TextField label="Note (optional)" value={note} onChange={(e) => setNote(e.target.value)} maxLength={200} />
      <div className="span-all">
        <ProblemAlert error={add.error} />
        <div className="button-row">
          <button type="submit" className="btn btn-primary" disabled={add.isPending}>
            {add.isPending ? 'Saving…' : 'Add contribution'}
          </button>
          <button type="button" className="btn" onClick={onDone}>
            Cancel
          </button>
        </div>
      </div>
    </form>
  );
}

function Contributions({ goal }: { goal: GoalResponse }) {
  const list = useQuery({ queryKey: queryKeys.goalContributions(goal.id), queryFn: () => goalsApi.contributions(goal.id) });
  if (list.isPending) return <p role="status">Loading contributions…</p>;
  if (list.error) return <ProblemAlert error={list.error} />;
  if (list.data.length === 0) return <p className="muted">No contributions yet.</p>;
  return (
    <div className="table-wrap">
      <table>
        <caption className="visually-hidden">Contributions to {goal.name}</caption>
        <thead>
          <tr>
            <th scope="col">Date</th>
            <th scope="col" className="num">
              Amount
            </th>
            <th scope="col">Note</th>
            <th scope="col">Recorded</th>
          </tr>
        </thead>
        <tbody>
          {list.data.map((c) => (
            <tr key={c.id}>
              <td className="nowrap">{formatLocalDate(c.date)}</td>
              <td className="num">
                <Money amount={c.amount} currency={c.currency} />
              </td>
              <td className="description-cell">{c.note ?? ''}</td>
              <td className="nowrap small">{formatInstant(c.createdAt)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function GoalItem({ goal }: { goal: GoalResponse }) {
  const invalidate = useInvalidatePlanning();
  const [mode, setMode] = useState<'view' | 'edit' | 'contribute'>('view');
  const [confirmArchive, setConfirmArchive] = useState(false);
  const archive = useMutation({ mutationFn: () => goalsApi.archive(goal.id, goal.version), onSuccess: invalidate });
  const [showHistory, setShowHistory] = useState(false);
  const info = goalStatusInfo(goal.status);
  const c = goal.currency;

  if (mode === 'edit') return <GoalForm goal={goal} onDone={() => setMode('view')} />;
  return (
    <li className="card goal-card">
      <div className="row-between">
        <h3>
          {goal.name}
          {goal.archived && <span className="badge badge-tone-neutral badge-gap">Archived</span>}
        </h3>
        <StatusBadge info={info} />
      </div>
      {goal.archived && (
        <p className="muted small">
          Archived {formatInstant(goal.archivedAt)}. Left out of safe to spend; contributions are kept. It can no longer be edited.
        </p>
      )}
      <ProgressBar percent={goal.percentSaved} tone={goal.status === 'ACHIEVED' ? 'ok' : 'neutral'} label="saved" />
      <dl className="detail-list">
        <dt>Target</dt>
        <dd>
          <Money amount={goal.targetAmount} currency={c} /> by {formatLocalDate(goal.targetDate)}
        </dd>
        <dt>Saved</dt>
        <dd>
          <Money amount={goal.saved} currency={c} />
        </dd>
        <dt>Still to save</dt>
        <dd>
          <Money amount={goal.remaining} currency={c} />
        </dd>
        <dt>Months remaining</dt>
        <dd>{goal.monthsRemaining}</dd>
        <dt>Needed each month</dt>
        <dd>
          <Money amount={goal.requiredMonthly} currency={c} />
        </dd>
        <dt>Saved this month</dt>
        <dd>
          <Money amount={goal.contributedThisMonth} currency={c} />
        </dd>
        <dt>Still to save this month</dt>
        <dd>
          <Money amount={goal.stillToSaveThisMonth} currency={c} />
        </dd>
      </dl>
      <ProblemAlert error={archive.error} />
      {mode === 'contribute' ? (
        <ContributionForm goal={goal} onDone={() => setMode('view')} />
      ) : confirmArchive ? (
        <div className="button-row" role="group" aria-label={`Archive ${goal.name}?`}>
          <span>Archive this goal? It stops counting towards safe to spend and can no longer be edited.</span>
          <button type="button" className="btn btn-danger" onClick={() => archive.mutate()} disabled={archive.isPending}>
            {archive.isPending ? 'Archiving…' : `Archive ${goal.name}`}
          </button>
          <button type="button" className="btn" onClick={() => setConfirmArchive(false)}>
            Keep
          </button>
        </div>
      ) : (
        <div className="button-row">
          {!goal.archived && (
            <>
              <button type="button" className="btn btn-primary" onClick={() => setMode('contribute')}>
                Add contribution<span className="visually-hidden"> to {goal.name}</span>
              </button>
              <button type="button" className="btn" onClick={() => setMode('edit')}>
                Edit<span className="visually-hidden"> {goal.name}</span>
              </button>
              <button type="button" className="btn btn-danger-outline" onClick={() => setConfirmArchive(true)}>
                Archive<span className="visually-hidden"> {goal.name}</span>
              </button>
            </>
          )}
          <button type="button" className="btn" aria-expanded={showHistory} onClick={() => setShowHistory((v) => !v)}>
            {showHistory ? 'Hide' : 'Show'} contributions<span className="visually-hidden"> to {goal.name}</span>
          </button>
        </div>
      )}
      {showHistory && <Contributions goal={goal} />}
    </li>
  );
}

function GoalsSection() {
  const [creating, setCreating] = useState(false);
  const [includeArchived, setIncludeArchived] = useState(false);
  const goals = useQuery({ queryKey: queryKeys.goalList(includeArchived), queryFn: () => goalsApi.list(includeArchived) });
  return (
    <section aria-labelledby="goals-title" className="section-gap">
      <div className="page-header">
        <h2 id="goals-title">Savings goals</h2>
        {!creating && (
          <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
            Add goal
          </button>
        )}
      </div>
      <label className="checkbox">
        <input type="checkbox" checked={includeArchived} onChange={(e) => setIncludeArchived(e.target.checked)} />
        Show archived goals
      </label>
      {creating && <GoalForm onDone={() => setCreating(false)} />}
      {goals.isPending && <p role="status">Loading goals…</p>}
      <ProblemAlert error={goals.error} />
      {goals.data?.length === 0 && !creating && (
        <div className="card">
          <p>No savings goals yet.</p>
        </div>
      )}
      {goals.data && goals.data.length > 0 && (
        <ul className="card-grid">
          {goals.data.map((g) => (
            <GoalItem key={g.id} goal={g} />
          ))}
        </ul>
      )}
    </section>
  );
}

export function BudgetsPage() {
  return (
    <section aria-labelledby="budgets-page-title">
      <h1 id="budgets-page-title">Budgets &amp; goals</h1>
      <BudgetsSection />
      <GoalsSection />
    </section>
  );
}
