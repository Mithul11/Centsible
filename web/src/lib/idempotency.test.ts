import { describe, expect, it } from 'vitest';
import { ActionKey, canonicalJson, entriesConfirmKey, sha256Hex, statementConfirmKey } from './idempotency';

describe('sha256Hex', () => {
  it('hashes length-prefixed parts', async () => {
    const h = await sha256Hex('abc');
    expect(h).toMatch(/^[0-9a-f]{64}$/);
    expect(await sha256Hex('ab', 'c')).not.toBe(await sha256Hex('a', 'bc'));
  });
});

describe('canonicalJson', () => {
  it('sorts object keys recursively', () => {
    expect(canonicalJson({ b: 1, a: { d: 2, c: 3 } })).toBe('{"a":{"c":3,"d":2},"b":1}');
    expect(canonicalJson([{ b: 1, a: 2 }])).toBe('[{"a":2,"b":1}]');
  });
});

describe('statementConfirmKey', () => {
  const file = new TextEncoder().encode('Date,Narration,Debit\n01/10/2026,AUTO,60.00\n');

  it('is deterministic for the same file and selection', async () => {
    const body = { accountId: 'a', rows: [{ amount: '60.00', category: 'Transport' }] };
    const k1 = await statementConfirmKey(file, body);
    const k2 = await statementConfirmKey(file, { rows: [{ category: 'Transport', amount: '60.00' }], accountId: 'a' });
    expect(k1).toBe(k2);
    expect(k1).toMatch(/^stmt-[0-9a-f]{64}$/);
    expect(k1.length).toBeLessThanOrEqual(255);
  });

  it('changes when the selection or file changes', async () => {
    const a = await statementConfirmKey(file, { rows: [1] });
    expect(await statementConfirmKey(file, { rows: [1, 2] })).not.toBe(a);
    expect(await statementConfirmKey(new TextEncoder().encode('other'), { rows: [1] })).not.toBe(a);
  });
});

describe('entriesConfirmKey', () => {
  it('differs per preview nonce', async () => {
    const body = { rows: [1] };
    expect(await entriesConfirmKey('n1', body)).toBe(await entriesConfirmKey('n1', body));
    expect(await entriesConfirmKey('n1', body)).not.toBe(await entriesConfirmKey('n2', body));
  });
});

describe('ActionKey', () => {
  it('reuses the key on retry of the same payload and renews it after success or a change', () => {
    let n = 0;
    const action = new ActionKey(() => `k${++n}`);
    expect(action.keyFor({ amount: '10' })).toBe('k1');
    expect(action.keyFor({ amount: '10' })).toBe('k1');
    expect(action.keyFor({ amount: '11' })).toBe('k2');
    action.complete();
    expect(action.keyFor({ amount: '11' })).toBe('k3');
  });
});
