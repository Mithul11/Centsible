import { useState } from 'react';

/** Copies text to the clipboard and announces the result. Never logs the value. */
export function CopyButton({ value, label = 'Copy' }: { value: string; label?: string }) {
  const [status, setStatus] = useState<'idle' | 'copied' | 'failed'>('idle');
  async function copy() {
    try {
      await navigator.clipboard.writeText(value);
      setStatus('copied');
    } catch {
      setStatus('failed');
    }
  }
  return (
    <>
      <button type="button" className="btn" onClick={() => void copy()}>
        {label}
      </button>
      <span role="status" className="copy-status">
        {status === 'copied' && 'Copied to clipboard.'}
        {status === 'failed' && 'Could not copy. Select the text and copy it manually.'}
      </span>
    </>
  );
}
