/**
 * Idempotency-Key helpers. A money-moving POST must send the same key when the same user action is retried,
 * and a new key for a new action. The server rejects the same key with a different body (422).
 */

/** Hex SHA-256 of the given parts (strings or bytes), each length-prefixed so boundaries are unambiguous. */
export async function sha256Hex(...parts: (string | ArrayBuffer | Uint8Array)[]): Promise<string> {
  const encoder = new TextEncoder();
  const chunks: Uint8Array[] = [];
  for (const part of parts) {
    const bytes = typeof part === 'string' ? encoder.encode(part) : part instanceof Uint8Array ? part : new Uint8Array(part);
    chunks.push(encoder.encode(`${bytes.length}:`), bytes);
  }
  const total = chunks.reduce((n, c) => n + c.length, 0);
  const joined = new Uint8Array(total);
  let offset = 0;
  for (const c of chunks) {
    joined.set(c, offset);
    offset += c.length;
  }
  const digest = await crypto.subtle.digest('SHA-256', joined);
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
}

/** Deterministic JSON (sorted object keys) so equal payloads always serialise identically. */
export function canonicalJson(value: unknown): string {
  return JSON.stringify(value, (_key, v: unknown) => {
    if (v && typeof v === 'object' && !Array.isArray(v)) {
      return Object.fromEntries(Object.entries(v as Record<string, unknown>).sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0)));
    }
    return v;
  });
}

/**
 * Key for confirming a statement preview: derived from the file content and the exact confirm body (selected
 * rows and their categories), so a double-click or a retry can never post twice, and editing the selection
 * produces a different key instead of a 422.
 */
export async function statementConfirmKey(fileBytes: ArrayBuffer | Uint8Array, body: unknown): Promise<string> {
  return `stmt-${await sha256Hex(fileBytes, canonicalJson(body))}`;
}

/** Key for confirming chat/manual entries: unique per preview (nonce), stable for the same confirm body. */
export async function entriesConfirmKey(previewNonce: string, body: unknown): Promise<string> {
  return `entry-${await sha256Hex(previewNonce, canonicalJson(body))}`;
}

/**
 * Tracks one key per user action. `keyFor(payload)` returns the same key while the payload is unchanged and the
 * action has not succeeded (so a retry reuses it); a changed payload or `complete()` starts a new action.
 */
export class ActionKey {
  private payload: string | null = null;
  private key: string | null = null;

  constructor(private readonly newKey: () => string = () => crypto.randomUUID()) {}

  keyFor(payload: unknown): string {
    const serialised = canonicalJson(payload);
    if (this.key === null || this.payload !== serialised) {
      this.payload = serialised;
      this.key = this.newKey();
    }
    return this.key;
  }

  /** Call after a successful response so the next submission is a new action. */
  complete(): void {
    this.payload = null;
    this.key = null;
  }
}
