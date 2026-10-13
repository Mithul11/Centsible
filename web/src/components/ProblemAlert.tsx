import { humanizeField, toApiError } from '../lib/problem';

/** Shows an RFC 7807 problem (title, detail, field errors) in readable form. */
export function ProblemAlert({ error, className }: { error: unknown; className?: string }) {
  if (!error) return null;
  const problem = toApiError(error);
  return (
    <div className={`alert alert-error ${className ?? ''}`} role="alert">
      <p className="alert-title">{problem.title}</p>
      {problem.detail && problem.detail !== problem.title && <p>{problem.detail}</p>}
      {problem.fieldErrors.length > 0 && (
        <ul>
          {problem.fieldErrors.map((fe, i) => (
            <li key={`${fe.field}-${i}`}>
              <strong>{humanizeField(fe.field)}</strong>: {fe.message}
            </li>
          ))}
        </ul>
      )}
      {problem.retryAfterSeconds !== null && <p>Try again in {problem.retryAfterSeconds} seconds.</p>}
      {problem.status === 409 && <p>Reload the page to get the latest version, then try again.</p>}
    </div>
  );
}
