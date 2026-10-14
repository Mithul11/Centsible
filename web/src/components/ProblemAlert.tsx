import { humanizeField, stripFieldPrefix, toApiError } from '../lib/problem';

/**
 * Shows an RFC 7807 problem (title, detail, field errors) in readable form. Field errors the form already shows next
 * to its inputs (`inlineFields`, compared after stripping `fieldPrefixes`) are left out of the list here.
 */
export function ProblemAlert({
  error,
  className,
  inlineFields,
  fieldPrefixes,
}: {
  error: unknown;
  className?: string;
  inlineFields?: readonly string[];
  fieldPrefixes?: readonly string[];
}) {
  if (!error) return null;
  const problem = toApiError(error);
  const listed = problem.fieldErrors.filter((fe) => !inlineFields?.includes(stripFieldPrefix(fe.field, fieldPrefixes)));
  const hiddenCount = problem.fieldErrors.length - listed.length;
  return (
    <div className={`alert alert-error ${className ?? ''}`} role="alert">
      <p className="alert-title">{problem.title}</p>
      {problem.detail && problem.detail !== problem.title && <p>{problem.detail}</p>}
      {hiddenCount > 0 && <p>Check the highlighted fields.</p>}
      {listed.length > 0 && (
        <ul>
          {listed.map((fe, i) => (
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
