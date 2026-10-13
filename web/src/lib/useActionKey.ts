import { useState } from 'react';
import { ActionKey } from './idempotency';

/** One Idempotency-Key tracker per form; see ActionKey. */
export function useActionKey(): ActionKey {
  const [actionKey] = useState(() => new ActionKey());
  return actionKey;
}
