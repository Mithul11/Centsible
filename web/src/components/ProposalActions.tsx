import { useId } from 'react';

export interface ProposalActionsProps {
  /** What is being decided, read out by screen readers, e.g. "category for Swiggy order". */
  subject: string;
  onApprove: () => void;
  onEdit: () => void;
  onReject: () => void;
  /** Disables all three while a decision is being sent. */
  pending?: boolean;
  /** Set once decided; the buttons are replaced by the outcome. */
  decided?: 'approved' | 'rejected' | null;
}

/**
 * Approve / Edit / Reject for anything proposed by an agent or import (categories, plans, agent writes).
 * Nothing is applied until the user approves. Reused by later screens.
 */
export function ProposalActions({ subject, onApprove, onEdit, onReject, pending = false, decided = null }: ProposalActionsProps) {
  const labelId = useId();
  if (decided) {
    return (
      <p className={`proposal-outcome proposal-${decided}`} role="status">
        {decided === 'approved' ? 'Approved' : 'Rejected'}
      </p>
    );
  }
  return (
    <div className="proposal-actions" role="group" aria-labelledby={labelId}>
      <span id={labelId} className="visually-hidden">
        Decide on {subject}
      </span>
      <button type="button" className="btn btn-primary" onClick={onApprove} disabled={pending}>
        Approve
      </button>
      <button type="button" className="btn" onClick={onEdit} disabled={pending}>
        Edit
      </button>
      <button type="button" className="btn btn-danger-outline" onClick={onReject} disabled={pending}>
        Reject
      </button>
    </div>
  );
}
