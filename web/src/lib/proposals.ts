/**
 * Turns a proposal's typed payload into readable rows. Amounts are formatted from their strings (never summed or
 * converted); dates are calendar dates. Payloads are checked at runtime: a kind or shape this app does not
 * understand is reported as unsupported so it can be rejected but never approved blind.
 */
import type {
  CategoryCorrectionItem,
  CategoryCorrectionsProposalPayload,
  MonthlyPlanProposalPayload,
  PlannedEventProposalPayload,
  PlanLine,
  ProposalResponse,
} from '../api/types';
import { formatLocalDate } from './dates';
import { formatMoney } from './money';
import { formatMonth, planLineKindLabel } from './planning';

export interface ProposalCell {
  text: string;
  /** In-app link for the cell, e.g. a transaction. */
  href?: string;
  numeric?: boolean;
}

export interface ProposalTable {
  caption: string;
  columns: string[];
  rows: ProposalCell[][];
}

export interface ProposalView {
  kindLabel: string;
  title: string;
  supported: boolean;
  details: { label: string; value: string }[];
  table?: ProposalTable;
  /** Free text from the agent (untrusted; render as text). */
  note?: string;
  /** Something the user should know before deciding. */
  caveat?: string;
}

const KIND_LABELS: Record<string, string> = {
  PLANNED_EVENT: 'Planned event',
  CATEGORY_CORRECTIONS: 'Category changes',
  MONTHLY_PLAN: 'Monthly plan',
};

export function proposalKindLabel(kind: string): string {
  return KIND_LABELS[kind] ?? kind;
}

const STATUS_LABELS: Record<string, string> = { PENDING: 'Waiting for you', APPROVED: 'Approved', REJECTED: 'Rejected' };
export function proposalStatusLabel(status: string): string {
  return STATUS_LABELS[status] ?? status;
}

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);
const isStr = (v: unknown): v is string => typeof v === 'string';
const isOptStr = (v: unknown): v is string | null | undefined => v == null || typeof v === 'string';

export function asPlannedEvent(payload: unknown): PlannedEventProposalPayload | null {
  if (!isObj(payload)) return null;
  const { title, kind, amount, date, category, note } = payload;
  if (!isStr(title) || (kind !== 'EXPENSE' && kind !== 'INCOME') || !isStr(amount) || !isStr(date)) return null;
  if (!isOptStr(category) || !isOptStr(note)) return null;
  return { title, kind, amount, date, category: category ?? null, note: note ?? null };
}

function asPlanLine(v: unknown): PlanLine | null {
  if (!isObj(v)) return null;
  const { kind, category, amount } = v;
  if ((kind !== 'INCOME' && kind !== 'EXPENSE' && kind !== 'SAVING') || !isStr(category) || !isStr(amount)) return null;
  return { kind, category, amount };
}

export function asMonthlyPlan(payload: unknown): MonthlyPlanProposalPayload | null {
  if (!isObj(payload) || !isStr(payload.month) || !isOptStr(payload.note) || !Array.isArray(payload.lines)) return null;
  const lines = payload.lines.map(asPlanLine);
  if (lines.some((l) => l === null)) return null;
  return { month: payload.month, note: payload.note ?? null, lines: lines as PlanLine[] };
}

function asCorrectionItem(v: unknown): CategoryCorrectionItem | null {
  if (!isObj(v)) return null;
  const { transactionId, expectedVersion, previousCategory, category } = v;
  if (!isStr(transactionId) || typeof expectedVersion !== 'number' || !isOptStr(previousCategory) || !isStr(category)) return null;
  return { transactionId, expectedVersion, previousCategory: previousCategory ?? null, category };
}

export function asCategoryCorrections(payload: unknown): CategoryCorrectionsProposalPayload | null {
  if (!isObj(payload) || !Array.isArray(payload.items)) return null;
  const items = payload.items.map(asCorrectionItem);
  if (items.some((i) => i === null)) return null;
  return { items: items as CategoryCorrectionItem[] };
}

/** Proposal amounts are INR (the payload records say so). */
const CURRENCY = 'INR';

export function describeProposal(proposal: Pick<ProposalResponse, 'kind' | 'payload'>): ProposalView {
  const kindLabel = proposalKindLabel(proposal.kind);
  switch (proposal.kind) {
    case 'PLANNED_EVENT': {
      const p = asPlannedEvent(proposal.payload);
      if (!p) break;
      const details = [
        { label: 'Type', value: p.kind === 'EXPENSE' ? 'Expense' : 'Income' },
        { label: 'Amount', value: formatMoney(p.amount, CURRENCY) },
        { label: 'Date', value: formatLocalDate(p.date) },
        { label: 'Category', value: p.category ?? 'None' },
      ];
      return {
        kindLabel,
        title: `${p.kind === 'EXPENSE' ? 'Planned expense' : 'Planned income'}: ${p.title}`,
        supported: true,
        details,
        note: p.note ?? undefined,
        caveat: 'Approving adds this planned event. It does not move any money.',
      };
    }
    case 'MONTHLY_PLAN': {
      const p = asMonthlyPlan(proposal.payload);
      if (!p) break;
      return {
        kindLabel,
        title: `Draft plan for ${formatMonth(p.month)}`,
        supported: true,
        details: [
          { label: 'Month', value: formatMonth(p.month) },
          { label: 'Lines', value: String(p.lines.length) },
        ],
        table: {
          caption: `Lines of the proposed plan for ${formatMonth(p.month)}`,
          columns: ['Type', 'Category', 'Amount'],
          rows: p.lines.map((l) => [
            { text: planLineKindLabel(l.kind) },
            { text: l.category },
            { text: formatMoney(l.amount, CURRENCY), numeric: true },
          ]),
        },
        note: p.note ?? undefined,
        caveat:
          'Approving creates a draft plan; Centsible calculates its totals then. You approve the plan itself separately on the Plan review page.',
      };
    }
    case 'CATEGORY_CORRECTIONS': {
      const p = asCategoryCorrections(proposal.payload);
      if (!p) break;
      const n = p.items.length;
      return {
        kindLabel,
        title: `Change the category of ${n} transaction${n === 1 ? '' : 's'}`,
        supported: true,
        details: [{ label: 'Transactions', value: String(n) }],
        table: {
          caption: 'Proposed category changes',
          columns: ['Transaction', 'Current category', 'Proposed category'],
          rows: p.items.map((item, i) => [
            { text: `Transaction ${i + 1}`, href: `/transactions/${encodeURIComponent(item.transactionId)}` },
            { text: item.previousCategory ?? 'Uncategorized' },
            { text: item.category },
          ]),
        },
        caveat:
          'Approving recategorises all of these and creates a rule per merchant. If any transaction changed since, approval is refused.',
      };
    }
    default:
      return {
        kindLabel,
        title: `${kindLabel} proposal`,
        supported: false,
        details: [],
        caveat: 'This version of the app cannot show this kind of proposal, so it cannot be approved here. You can reject it.',
      };
  }
  return {
    kindLabel,
    title: `${kindLabel} proposal`,
    supported: false,
    details: [],
    caveat: 'The proposal content could not be read, so it cannot be approved here. You can reject it.',
  };
}
