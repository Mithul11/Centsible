import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { proposalsApi, queryKeys } from '../api/endpoints';
import { PROPOSAL_STATUSES, type ProposalResponse, type ProposalStatus } from '../api/types';
import { SelectField } from '../components/Field';
import { ProblemAlert } from '../components/ProblemAlert';
import { ProposalActions } from '../components/ProposalActions';
import { formatInstant } from '../lib/dates';
import { ApiError } from '../lib/problem';
import { asMonthlyPlan, asPlannedEvent, describeProposal, proposalStatusLabel } from '../lib/proposals';
import { shiftMonth, currentMonthInIndia } from '../lib/planning';
import { EventForm, PlanEditor } from './PlansPage';

type StatusFilter = ProposalStatus | 'ALL';

/** 403 and 409 on a decision, explained in plain words. */
function decisionError(error: unknown): unknown {
  if (error instanceof ApiError && error.status === 403) {
    return new ApiError({
      status: 403,
      title: 'Deciding needs a signed-in session',
      detail: 'Only you, signed in to the Centsible app, can approve or reject a proposal. Personal access tokens and agents never can.',
    });
  }
  if (error instanceof ApiError && error.status === 409) {
    return new ApiError({
      status: 409,
      title: 'This proposal can no longer be applied as it is',
      detail:
        error.detail ??
        'It was already decided, or the data it changes has been edited since it was proposed. The list has been refreshed.',
    });
  }
  return error;
}

function ProposalCard({ proposal, onNotice }: { proposal: ProposalResponse; onNotice: (text: string) => void }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [editing, setEditing] = useState(false);
  const view = describeProposal(proposal);
  const pending = proposal.status === 'PENDING';

  function refresh() {
    void queryClient.invalidateQueries({ queryKey: queryKeys.proposals });
  }
  const onDecided = () => {
    refresh();
    void queryClient.invalidateQueries({ queryKey: queryKeys.plans });
    void queryClient.invalidateQueries({ queryKey: queryKeys.plannedEvents });
    void queryClient.invalidateQueries({ queryKey: queryKeys.transactions });
    void queryClient.invalidateQueries({ queryKey: queryKeys.rules });
  };
  const approve = useMutation({
    mutationFn: () => proposalsApi.approve(proposal.id),
    onSuccess: () => {
      onNotice(`Approved: ${view.title}.`);
      onDecided();
    },
    onError: (e) => {
      if (e instanceof ApiError && e.status === 409) refresh();
    },
  });
  const reject = useMutation<ProposalResponse, Error, boolean>({
    mutationFn: () => proposalsApi.reject(proposal.id),
    onSuccess: (_data, afterEdit) => {
      onNotice(afterEdit ? `Your version was saved and the proposal “${view.title}” was rejected.` : `Rejected: ${view.title}.`);
      onDecided();
    },
    onError: (e) => {
      if (e instanceof ApiError && e.status === 409) refresh();
    },
  });
  const busy = approve.isPending || reject.isPending;

  function onEdit() {
    if (proposal.kind === 'CATEGORY_CORRECTIONS') {
      // The API cannot apply part of a proposal: the user fixes categories themselves, then rejects this one.
      void navigate('/categories');
      return;
    }
    setEditing(true);
  }

  // The user's own version is created directly; the agent's proposal is then rejected so nothing is applied twice.
  const afterOwnSave = () => reject.mutate(true);

  const event = proposal.kind === 'PLANNED_EVENT' ? asPlannedEvent(proposal.payload) : null;
  const plan = proposal.kind === 'MONTHLY_PLAN' ? asMonthlyPlan(proposal.payload) : null;
  const titleId = `proposal-${proposal.id}`;

  return (
    <li className="card" aria-labelledby={titleId}>
      <div className="row-between">
        <div>
          <p className="muted small">{view.kindLabel}</p>
          <h2 id={titleId} className="untrusted-text">
            {view.title}
          </h2>
        </div>
        <span className={`badge badge-tone-${pending ? 'warn' : proposal.status === 'APPROVED' ? 'ok' : 'neutral'}`}>
          {proposalStatusLabel(proposal.status)}
        </span>
      </div>
      {view.details.length > 0 && (
        <dl className="detail-list">
          {view.details.map((d) => (
            <div key={d.label} className="contents">
              <dt>{d.label}</dt>
              <dd className="untrusted-text">{d.value}</dd>
            </div>
          ))}
        </dl>
      )}
      {view.note && (
        <p>
          <span className="muted">Note from the assistant: </span>
          <span className="untrusted-text">{view.note}</span>
        </p>
      )}
      {view.table && (
        <div className="table-wrap">
          <table>
            <caption className="visually-hidden">{view.table.caption}</caption>
            <thead>
              <tr>
                {view.table.columns.map((c, i) => (
                  <th key={c} scope="col" className={view.table?.rows[0]?.[i]?.numeric ? 'num' : undefined}>
                    {c}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {view.table.rows.map((row, r) => (
                <tr key={r}>
                  {row.map((cell, c) => (
                    <td key={c} className={cell.numeric ? 'num' : 'untrusted-text'}>
                      {cell.href ? <Link to={cell.href}>{cell.text}</Link> : cell.text}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {view.caveat && <p className="muted small">{view.caveat}</p>}
      <p className="muted small">
        Proposed {proposal.createdByAgent ? `by the ${proposal.createdByAgent} ` : ''}on {formatInstant(proposal.createdAt)}
        {proposal.decidedAt && `, decided ${formatInstant(proposal.decidedAt)}`}
        {proposal.appliedRef && proposal.status === 'APPROVED' && (
          <>
            {' '}
            · <Link to="/plans">See it on Plan review</Link>
          </>
        )}
      </p>

      <ProblemAlert error={decisionError(approve.error ?? reject.error)} />

      {pending && editing && event && (
        <EventForm
          heading="Your version of this planned event"
          initial={event}
          onSaved={afterOwnSave}
          onDone={() => setEditing(false)}
        />
      )}
      {pending && editing && plan && (
        <PlanEditor
          heading="Your version of this plan"
          initial={plan}
          defaultMonth={plan.month || shiftMonth(currentMonthInIndia(), 1)}
          onSaved={afterOwnSave}
          onDone={() => setEditing(false)}
        />
      )}
      {pending && editing && (
        <p className="muted small">Saving creates it as your own entry; the proposal is then rejected so nothing is added twice.</p>
      )}
      {pending && !editing && (
        <>
          {proposal.kind === 'CATEGORY_CORRECTIONS' && (
            <p className="muted small">Edit opens category review, where you can set categories yourself. Then reject this proposal.</p>
          )}
          {view.supported ? (
            <ProposalActions
              subject={view.title}
              onApprove={() => approve.mutate()}
              onEdit={onEdit}
              onReject={() => reject.mutate(false)}
              pending={busy}
            />
          ) : (
            <div className="button-row">
              <button type="button" className="btn btn-danger-outline" onClick={() => reject.mutate(false)} disabled={busy}>
                Reject<span className="visually-hidden"> {view.title}</span>
              </button>
            </div>
          )}
        </>
      )}
    </li>
  );
}

export function ProposalsPage() {
  const [status, setStatus] = useState<StatusFilter>('PENDING');
  const [notice, setNotice] = useState<string | null>(null);
  const proposals = useQuery({
    queryKey: queryKeys.proposalList(status),
    queryFn: () => proposalsApi.list(status === 'ALL' ? undefined : status),
  });
  return (
    <section aria-labelledby="proposals-title">
      <h1 id="proposals-title">Proposals</h1>
      <p className="muted">
        The assistant never changes your data directly. It proposes changes here and nothing is applied until you approve.
      </p>
      <div className="toolbar">
        <SelectField label="Show" value={status} onChange={(e) => setStatus(e.target.value as StatusFilter)} fieldClassName="field-narrow">
          {PROPOSAL_STATUSES.map((s) => (
            <option key={s} value={s}>
              {proposalStatusLabel(s)}
            </option>
          ))}
          <option value="ALL">All</option>
        </SelectField>
      </div>
      <div role="status">{notice && <p className="alert alert-success">{notice}</p>}</div>
      {proposals.isPending && <p>Loading proposals…</p>}
      <ProblemAlert error={proposals.error} />
      {proposals.data?.length === 0 && (
        <div className="card">
          <p>{status === 'PENDING' ? 'Nothing is waiting for you.' : 'No proposals to show.'}</p>
          <p>
            Ask the assistant on the <Link to="/chat">Chat</Link> page to plan an event, draft a monthly plan or tidy up categories.
          </p>
        </div>
      )}
      {proposals.data && proposals.data.length > 0 && (
        <ul className="plain-list stack">
          {proposals.data.map((p) => (
            <ProposalCard key={`${p.id}-${p.version}-${p.status}`} proposal={p} onNotice={setNotice} />
          ))}
        </ul>
      )}
    </section>
  );
}
