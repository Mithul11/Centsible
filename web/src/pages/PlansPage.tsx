import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { plansApi, proposalsApi, queryKeys } from '../api/endpoints';
import {
  PLAN_LINE_KINDS,
  PLANNED_EVENT_KINDS,
  type PlanLine,
  type PlanLineKind,
  type PlannedEventKind,
  type PlannedEventRequest,
  type PlannedEventResponse,
  type PlanResponse,
} from '../api/types';
import { CATEGORY_LIST_ID } from '../components/CategoryOptions';
import { AmountField, SelectField, TextAreaField, TextField } from '../components/Field';
import { Money } from '../components/Money';
import { MonthPicker } from '../components/MonthPicker';
import { ProblemAlert } from '../components/ProblemAlert';
import { ProposalActions } from '../components/ProposalActions';
import { formatInstant, formatLocalDate } from '../lib/dates';
import { LEDGER_AMOUNT, normalizeAmountInput, validateAmount } from '../lib/money';
import { ApiError, fieldErrorMap, mergeFieldErrors } from '../lib/problem';
import { currentMonthInIndia, formatMonth, isValidMonth, monthBounds, planLineKindLabel, shiftMonth } from '../lib/planning';

// ---------------------------------------------------------------- planned events

export interface EventFormProps {
  /** Edit this event; omit to create one. */
  event?: PlannedEventResponse;
  /** Prefill a new event (e.g. from a proposal the user is editing). */
  initial?: { title?: string; kind?: PlannedEventKind; amount?: string; date?: string; category?: string | null; note?: string | null };
  heading?: string;
  onDone: () => void;
  /** Called after a successful save, before onDone. */
  onSaved?: (saved: PlannedEventResponse) => void;
}

const EVENT_FIELDS = { title: 'title', amount: 'amount', date: 'date', category: 'category', note: 'note' } as const;

export function EventForm({ event, initial, heading: headingProp, onDone, onSaved }: EventFormProps) {
  const queryClient = useQueryClient();
  const [title, setTitle] = useState(event?.title ?? initial?.title ?? '');
  const [kind, setKind] = useState<PlannedEventKind>(event?.kind ?? initial?.kind ?? 'EXPENSE');
  const [amount, setAmount] = useState(event?.amount ?? initial?.amount ?? '');
  const [date, setDate] = useState(event?.date ?? initial?.date ?? '');
  const [category, setCategory] = useState(event?.category ?? initial?.category ?? '');
  const [note, setNote] = useState(event?.note ?? initial?.note ?? '');
  const [clientErrors, setErrors] = useState<Record<string, string>>({});

  const save = useMutation({
    mutationFn: (body: PlannedEventRequest) =>
      event ? plansApi.updateEvent(event.id, { expectedVersion: event.version, event: body }) : plansApi.createEvent(body),
    onSuccess: (saved) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.plannedEvents });
      onSaved?.(saved);
      onDone();
    },
  });
  const errors = mergeFieldErrors(clientErrors, save.error, EVENT_FIELDS, ['event.']);

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    const next: Record<string, string> = {};
    if (!title.trim()) next.title = 'Enter a title.';
    const amountError = validateAmount(amount, LEDGER_AMOUNT, { required: true, positive: true });
    if (amountError) next.amount = amountError;
    if (!date) next.date = 'Choose a date.';
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    const body: PlannedEventRequest = { title: title.trim(), kind, amount: normalizeAmountInput(amount), date };
    if (category.trim()) body.category = category.trim();
    if (note.trim()) body.note = note.trim();
    if (event) body.currency = event.currency;
    save.mutate(body);
  }

  const heading = headingProp ?? (event ? `Edit ${event.title}` : 'New planned event');
  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-label={heading}>
      <h3 className="span-all">{heading}</h3>
      <TextField label="Title" value={title} onChange={(e) => setTitle(e.target.value)} error={errors.title} maxLength={100} required />
      <SelectField label="Type" value={kind} onChange={(e) => setKind(e.target.value as PlannedEventKind)}>
        {PLANNED_EVENT_KINDS.map((k) => (
          <option key={k} value={k}>
            {k === 'EXPENSE' ? 'Expense' : 'Income'}
          </option>
        ))}
      </SelectField>
      <AmountField label="Amount" value={amount} onChange={(e) => setAmount(e.target.value)} error={errors.amount} required />
      <TextField label="Date" type="date" value={date} onChange={(e) => setDate(e.target.value)} error={errors.date} required />
      <TextField
        label="Category (optional)"
        value={category}
        onChange={(e) => setCategory(e.target.value)}
        maxLength={64}
        list={CATEGORY_LIST_ID}
        error={errors.category}
      />
      <TextField label="Note (optional)" value={note} onChange={(e) => setNote(e.target.value)} maxLength={200} error={errors.note} />
      <div className="span-all">
        <ProblemAlert error={save.error} inlineFields={Object.values(EVENT_FIELDS)} fieldPrefixes={['event.']} />
        <div className="button-row">
          <button type="submit" className="btn btn-primary" disabled={save.isPending}>
            {save.isPending ? 'Saving…' : 'Save event'}
          </button>
          <button type="button" className="btn" onClick={onDone}>
            Cancel
          </button>
        </div>
      </div>
    </form>
  );
}

function EventRow({ event, onEdit }: { event: PlannedEventResponse; onEdit: () => void }) {
  const queryClient = useQueryClient();
  const [confirm, setConfirm] = useState(false);
  const cancel = useMutation({
    mutationFn: () => plansApi.cancelEvent(event.id, event.version),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: queryKeys.plannedEvents }),
  });
  const cancelled = event.status === 'CANCELLED';
  return (
    <tr className={cancelled ? 'row-cancelled' : undefined}>
      <td className="nowrap">{formatLocalDate(event.date)}</td>
      <td className="description-cell">
        {event.title}
        {event.note && <span className="muted small block">{event.note}</span>}
      </td>
      <td>{event.kind === 'EXPENSE' ? 'Expense' : 'Income'}</td>
      <td>{event.category ?? '—'}</td>
      <td className="num">
        <Money amount={event.amount} currency={event.currency} />
      </td>
      <td>{cancelled ? <span className="badge badge-tone-neutral">Cancelled</span> : <span className="badge badge-tone-ok">Planned</span>}</td>
      <td>
        {!cancelled && (
          <div className="button-row button-row-tight">
            <button type="button" className="btn" onClick={onEdit}>
              Edit<span className="visually-hidden"> {event.title}</span>
            </button>
            {confirm ? (
              <>
                <button type="button" className="btn btn-danger" onClick={() => cancel.mutate()} disabled={cancel.isPending}>
                  Confirm cancel<span className="visually-hidden"> {event.title}</span>
                </button>
                <button type="button" className="btn" onClick={() => setConfirm(false)}>
                  Keep
                </button>
              </>
            ) : (
              <button type="button" className="btn btn-danger-outline" onClick={() => setConfirm(true)}>
                Cancel event<span className="visually-hidden"> {event.title}</span>
              </button>
            )}
          </div>
        )}
        <ProblemAlert error={cancel.error} />
      </td>
    </tr>
  );
}

function PlannedEventsSection() {
  const startMonth = currentMonthInIndia();
  const [from, setFrom] = useState(monthBounds(startMonth).from);
  const [to, setTo] = useState(monthBounds(shiftMonth(startMonth, 5)).to);
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<PlannedEventResponse | null>(null);
  const rangeValid = from !== '' && to !== '' && from <= to;
  const events = useQuery({
    queryKey: queryKeys.plannedEventRange(from, to),
    queryFn: () => plansApi.listEvents(from, to),
    enabled: rangeValid,
  });

  return (
    <section aria-labelledby="events-title">
      <div className="page-header">
        <h2 id="events-title">Planned events</h2>
        {!creating && !editing && (
          <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
            Add planned event
          </button>
        )}
      </div>
      <p className="muted">One-off income or expenses you expect, such as a wedding, school fees or a bonus.</p>
      <div className="filter-grid">
        <TextField label="From" type="date" value={from} onChange={(e) => setFrom(e.target.value)} />
        <TextField
          label="To"
          type="date"
          value={to}
          onChange={(e) => setTo(e.target.value)}
          error={!rangeValid && from && to ? 'The end date must be on or after the start date.' : null}
        />
      </div>
      {creating && <EventForm onDone={() => setCreating(false)} />}
      {editing && <EventForm key={editing.id} event={editing} onDone={() => setEditing(null)} />}
      {events.isFetching && events.isPending && <p role="status">Loading planned events…</p>}
      <ProblemAlert error={events.error} />
      {events.data?.length === 0 && <p>No planned events in this period.</p>}
      {events.data && events.data.length > 0 && (
        <div className="table-wrap">
          <table>
            <caption className="visually-hidden">Planned events</caption>
            <thead>
              <tr>
                <th scope="col">Date</th>
                <th scope="col">Title</th>
                <th scope="col">Type</th>
                <th scope="col">Category</th>
                <th scope="col" className="num">
                  Amount
                </th>
                <th scope="col">Status</th>
                <th scope="col">
                  <span className="visually-hidden">Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {events.data.map((ev) => (
                <EventRow
                  key={ev.id}
                  event={ev}
                  onEdit={() => {
                    setCreating(false);
                    setEditing(ev);
                  }}
                />
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

// ---------------------------------------------------------------- monthly plans

interface LineDraft {
  key: number;
  kind: PlanLineKind;
  category: string;
  amount: string;
}

let lineSeq = 0;
const newLine = (line?: PlanLine): LineDraft => ({
  key: ++lineSeq,
  kind: line?.kind ?? 'EXPENSE',
  category: line?.category ?? '',
  amount: line?.amount ?? '',
});

export interface PlanEditorProps {
  plan?: PlanResponse;
  /** Prefill a new draft (e.g. from a proposal the user is editing). */
  initial?: { month: string; note: string | null; lines: PlanLine[] };
  defaultMonth: string;
  heading?: string;
  onDone: () => void;
  onSaved?: (saved: PlanResponse) => void;
}

export function PlanEditor({ plan, initial, defaultMonth, heading: headingProp, onDone, onSaved }: PlanEditorProps) {
  const queryClient = useQueryClient();
  const [month, setMonth] = useState(plan?.month ?? initial?.month ?? defaultMonth);
  const [note, setNote] = useState(plan?.note ?? initial?.note ?? '');
  const [lines, setLines] = useState<LineDraft[]>(() => {
    const source = plan?.lines ?? initial?.lines;
    return source ? source.map((l) => newLine(l)) : [newLine({ kind: 'INCOME', category: '', amount: '' })];
  });
  const [clientErrors, setErrors] = useState<Record<string, string>>({});

  const save = useMutation({
    mutationFn: (body: { note?: string; lines: PlanLine[] }) =>
      plan ? plansApi.update(plan.id, { expectedVersion: plan.version, ...body }) : plansApi.create({ month, ...body }),
    onSuccess: (saved) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.plans });
      onSaved?.(saved);
      onDone();
    },
  });
  // Server field errors ("lines[2].amount") are shown next to the matching line.
  const server = fieldErrorMap(save.error);
  const errors: Record<string, string> = { ...clientErrors };
  lines.forEach((l, i) => {
    const category = server[`lines[${i}].category`];
    const amount = server[`lines[${i}].amount`];
    if (!errors[`category-${l.key}`] && category) errors[`category-${l.key}`] = category;
    if (!errors[`amount-${l.key}`] && amount) errors[`amount-${l.key}`] = amount;
  });
  if (!errors.month && server.month) errors.month = server.month;
  if (!errors.lines && server.lines) errors.lines = server.lines;
  const inlineFields = ['month', 'lines', ...lines.flatMap((_, i) => [`lines[${i}].category`, `lines[${i}].amount`])];

  function update(key: number, patch: Partial<LineDraft>) {
    setLines((ls) => ls.map((l) => (l.key === key ? { ...l, ...patch } : l)));
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    const next: Record<string, string> = {};
    if (!plan && !isValidMonth(month)) next.month = 'Choose a month.';
    if (lines.length === 0) next.lines = 'Add at least one line.';
    lines.forEach((l) => {
      if (!l.category.trim()) next[`category-${l.key}`] = 'Enter a category.';
      const amountError = validateAmount(l.amount, LEDGER_AMOUNT, { required: true });
      if (amountError) next[`amount-${l.key}`] = amountError;
    });
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    const body: { note?: string; lines: PlanLine[] } = {
      lines: lines.map((l) => ({ kind: l.kind, category: l.category.trim(), amount: normalizeAmountInput(l.amount) })),
    };
    if (note.trim()) body.note = note.trim();
    save.mutate(body);
  }

  const heading = headingProp ?? (plan ? `Edit draft plan for ${formatMonth(plan.month)}` : 'New draft plan');
  return (
    <form className="card" onSubmit={onSubmit} noValidate aria-label={heading}>
      <h3>{heading}</h3>
      {!plan && <MonthPicker month={month} onChange={setMonth} label="Plan month" />}
      {errors.month && <p className="field-error">{errors.month}</p>}
      <TextAreaField label="Note (optional)" value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} rows={2} />
      <fieldset className="plan-lines">
        <legend>Lines</legend>
        {lines.map((l, i) => (
          <div key={l.key} className="plan-line">
            <SelectField label={`Line ${i + 1} type`} value={l.kind} onChange={(e) => update(l.key, { kind: e.target.value as PlanLineKind })}>
              {PLAN_LINE_KINDS.map((k) => (
                <option key={k} value={k}>
                  {planLineKindLabel(k)}
                </option>
              ))}
            </SelectField>
            <TextField
              label={`Line ${i + 1} category`}
              value={l.category}
              onChange={(e) => update(l.key, { category: e.target.value })}
              error={errors[`category-${l.key}`]}
              maxLength={64}
              list={CATEGORY_LIST_ID}
            />
            <AmountField
              label={`Line ${i + 1} amount`}
              value={l.amount}
              onChange={(e) => update(l.key, { amount: e.target.value })}
              error={errors[`amount-${l.key}`]}
            />
            <button type="button" className="btn btn-danger-outline" onClick={() => setLines((ls) => ls.filter((x) => x.key !== l.key))}>
              Remove<span className="visually-hidden"> line {i + 1}</span>
            </button>
          </div>
        ))}
        {errors.lines && <p className="field-error">{errors.lines}</p>}
        <button type="button" className="btn" onClick={() => setLines((ls) => [...ls, newLine()])} disabled={lines.length >= 100}>
          Add line
        </button>
      </fieldset>
      <p className="muted small">Totals are calculated by Centsible when you save.</p>
      <ProblemAlert error={save.error} inlineFields={inlineFields} />
      <div className="button-row">
        <button type="submit" className="btn btn-primary" disabled={save.isPending}>
          {save.isPending ? 'Saving…' : 'Save draft'}
        </button>
        <button type="button" className="btn" onClick={onDone}>
          Cancel
        </button>
      </div>
    </form>
  );
}

function approvalError(error: unknown): unknown {
  if (error instanceof ApiError && error.status === 403) {
    return new ApiError({
      status: 403,
      title: 'Approval needs a signed-in session',
      detail: 'Plans can only be approved by you in the Centsible app, not with a personal access token. Sign in again and retry.',
    });
  }
  return error;
}

const PLAN_BADGES: Record<string, { label: string; tone: string }> = {
  DRAFT: { label: 'Draft, waiting for you', tone: 'warn' },
  APPROVED: { label: 'Approved', tone: 'ok' },
  DISCARDED: { label: 'Discarded', tone: 'neutral' },
};

function PlanCard({ plan, onEdit }: { plan: PlanResponse; onEdit: () => void }) {
  const queryClient = useQueryClient();
  const [confirmDiscard, setConfirmDiscard] = useState(false);
  const approve = useMutation({
    mutationFn: () => plansApi.approve(plan.id, plan.version),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: queryKeys.plans }),
  });
  const discard = useMutation({
    mutationFn: () => plansApi.discard(plan.id, plan.version),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: queryKeys.plans }),
  });
  const c = plan.currency;
  const draft = plan.status === 'DRAFT';
  const badge = PLAN_BADGES[plan.status] ?? { label: plan.status, tone: 'neutral' };

  return (
    <li className={`card plan-card ${draft ? 'plan-draft' : ''}`}>
      <div className="row-between">
        <h3>Plan for {formatMonth(plan.month)}</h3>
        <span className={`badge badge-tone-${badge.tone}`}>{badge.label}</span>
      </div>
      {plan.note && <p className="untrusted-text">{plan.note}</p>}
      <div className="table-wrap">
        <table>
          <caption className="visually-hidden">Lines of the plan for {formatMonth(plan.month)}</caption>
          <thead>
            <tr>
              <th scope="col">Type</th>
              <th scope="col">Category</th>
              <th scope="col" className="num">
                Amount
              </th>
            </tr>
          </thead>
          <tbody>
            {plan.lines.map((l, i) => (
              <tr key={i}>
                <td>{planLineKindLabel(l.kind)}</td>
                <td className="description-cell">{l.category}</td>
                <td className="num">
                  <Money amount={l.amount} currency={c} />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <dl className="breakdown">
        <dt>Total income</dt>
        <dd>
          <Money amount={plan.totalIncome} currency={c} />
        </dd>
        <dt>Total expenses</dt>
        <dd>
          <Money amount={plan.totalExpense} currency={c} />
        </dd>
        <dt>Total savings</dt>
        <dd>
          <Money amount={plan.totalSaving} currency={c} />
        </dd>
        <dt className="breakdown-total">Net (income less expenses and savings)</dt>
        <dd className="breakdown-total">
          <Money amount={plan.net} currency={c} />
        </dd>
      </dl>
      <p className="muted small">
        Created {formatInstant(plan.createdAt)}
        {plan.approvedAt && `, approved ${formatInstant(plan.approvedAt)}`}
      </p>
      {draft && (
        <>
          <ProblemAlert error={approvalError(approve.error) ?? discard.error} />
          {confirmDiscard ? (
            <div className="button-row" role="group" aria-label={`Discard the plan for ${formatMonth(plan.month)}?`}>
              <span>Discard this draft? It is kept for your records but can no longer be edited or approved.</span>
              <button type="button" className="btn btn-danger" onClick={() => discard.mutate()} disabled={discard.isPending}>
                {discard.isPending ? 'Discarding…' : 'Discard draft'}
              </button>
              <button type="button" className="btn" onClick={() => setConfirmDiscard(false)} disabled={discard.isPending}>
                Keep
              </button>
            </div>
          ) : (
            <ProposalActions
              subject={`the plan for ${formatMonth(plan.month)}`}
              onApprove={() => approve.mutate()}
              onEdit={onEdit}
              onReject={() => setConfirmDiscard(true)}
              pending={approve.isPending}
            />
          )}
        </>
      )}
    </li>
  );
}

function PlansSection() {
  const [filter, setFilter] = useState<'all' | 'month'>('all');
  const [month, setMonth] = useState(() => shiftMonth(currentMonthInIndia(), 1));
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<PlanResponse | null>(null);
  const [showDiscarded, setShowDiscarded] = useState(false);
  const queryMonth = filter === 'month' ? month : undefined;
  const plans = useQuery({
    queryKey: queryKeys.planList(queryMonth, showDiscarded),
    queryFn: () => plansApi.list(queryMonth, showDiscarded),
  });
  const visible = plans.data ?? [];

  return (
    <section aria-labelledby="plans-title" className="section-gap">
      <div className="page-header">
        <h2 id="plans-title">Monthly plans</h2>
        {!creating && !editing && (
          <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
            New draft plan
          </button>
        )}
      </div>
      <p className="muted">Plans start as drafts, whether you or the planner create them. Nothing applies until you approve.</p>
      <div className="toolbar">
        <SelectField label="Show" value={filter} onChange={(e) => setFilter(e.target.value as 'all' | 'month')} fieldClassName="field-narrow">
          <option value="all">All months</option>
          <option value="month">One month</option>
        </SelectField>
        {filter === 'month' && <MonthPicker month={month} onChange={setMonth} />}
        <label className="checkbox">
          <input type="checkbox" checked={showDiscarded} onChange={(e) => setShowDiscarded(e.target.checked)} />
          Show discarded drafts
        </label>
      </div>
      {creating && <PlanEditor defaultMonth={month} onDone={() => setCreating(false)} />}
      {editing && <PlanEditor key={editing.id} plan={editing} defaultMonth={editing.month} onDone={() => setEditing(null)} />}
      {plans.isPending && <p role="status">Loading plans…</p>}
      <ProblemAlert error={plans.error} />
      {plans.data && visible.length === 0 && <p>No plans to show.</p>}
      {visible.length > 0 && (
        <ul className="plain-list stack">
          {visible.map((p) => (
            <PlanCard
              key={p.id}
              plan={p}
              onEdit={() => {
                setCreating(false);
                setEditing(p);
              }}
            />
          ))}
        </ul>
      )}
    </section>
  );
}

/** Points to agent proposals waiting for a decision. Hidden when there are none or they cannot be read. */
function PendingProposalsCallout() {
  const pending = useQuery({ queryKey: queryKeys.proposalList('PENDING'), queryFn: () => proposalsApi.list('PENDING') });
  const n = pending.data?.length ?? 0;
  if (n === 0) return null;
  return (
    <p className="alert alert-info">
      {n} proposal{n === 1 ? '' : 's'} from the assistant {n === 1 ? 'is' : 'are'} waiting for you.{' '}
      <Link to="/proposals">Review proposals</Link>
    </p>
  );
}

export function PlansPage() {
  return (
    <section aria-labelledby="plans-page-title">
      <h1 id="plans-page-title">Plan review</h1>
      <PendingProposalsCallout />
      <PlannedEventsSection />
      <PlansSection />
    </section>
  );
}
