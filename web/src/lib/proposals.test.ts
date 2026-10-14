import { describe, expect, it } from 'vitest';
import { describeProposal, proposalKindLabel } from './proposals';

describe('describeProposal', () => {
  it('formats a planned event with lakh grouping and a calendar date', () => {
    const view = describeProposal({
      kind: 'PLANNED_EVENT',
      payload: { title: 'Wedding gift', kind: 'EXPENSE', amount: '125000.5', date: '2026-11-14', category: 'Gifts', note: 'Cousin' },
    });
    expect(view.supported).toBe(true);
    expect(view.title).toBe('Planned expense: Wedding gift');
    expect(view.details).toEqual([
      { label: 'Type', value: 'Expense' },
      { label: 'Amount', value: '₹1,25,000.50' },
      { label: 'Date', value: '14 Nov 2026' },
      { label: 'Category', value: 'Gifts' },
    ]);
    expect(view.note).toBe('Cousin');
  });

  it('lists monthly plan lines without computing totals', () => {
    const view = describeProposal({
      kind: 'MONTHLY_PLAN',
      payload: {
        month: '2026-11',
        note: null,
        lines: [
          { kind: 'INCOME', category: 'Salary', amount: '150000' },
          { kind: 'SAVING', category: 'Emergency fund', amount: '20000.0000' },
        ],
      },
    });
    expect(view.title).toBe('Draft plan for November 2026');
    expect(view.table?.rows).toEqual([
      [{ text: 'Income' }, { text: 'Salary' }, { text: '₹1,50,000.00', numeric: true }],
      [{ text: 'Saving' }, { text: 'Emergency fund' }, { text: '₹20,000.00', numeric: true }],
    ]);
    expect(view.details.some((d) => /total/i.test(d.label))).toBe(false);
  });

  it('links each category correction to its transaction', () => {
    const view = describeProposal({
      kind: 'CATEGORY_CORRECTIONS',
      payload: { items: [{ transactionId: 'a b', expectedVersion: 2, previousCategory: null, category: 'Food' }] },
    });
    expect(view.title).toBe('Change the category of 1 transaction');
    expect(view.table?.rows[0]).toEqual([
      { text: 'Transaction 1', href: '/transactions/a%20b' },
      { text: 'Uncategorized' },
      { text: 'Food' },
    ]);
  });

  it('marks unknown kinds and malformed payloads as unsupported', () => {
    expect(describeProposal({ kind: 'WATCHLIST_ITEM', payload: {} }).supported).toBe(false);
    expect(describeProposal({ kind: 'PLANNED_EVENT', payload: { title: 'x', kind: 'EXPENSE', amount: 5, date: '2026-01-01' } }).supported).toBe(
      false,
    );
    expect(describeProposal({ kind: 'MONTHLY_PLAN', payload: { month: '2026-11', lines: [{ kind: 'BONUS' }] } }).supported).toBe(false);
  });

  it('labels kinds', () => {
    expect(proposalKindLabel('CATEGORY_CORRECTIONS')).toBe('Category changes');
    expect(proposalKindLabel('NEW_KIND')).toBe('NEW_KIND');
  });
});
