/**
 * RFC 7807 problem details as returned by the Centsible API (Spring's ProblemDetail), turned into an Error the
 * UI can show. Field errors are read from common shapes (`errors` array or `fieldErrors` map) when present.
 */

export interface FieldError {
  field: string;
  message: string;
}

export class ApiError extends Error {
  readonly status: number;
  readonly title: string;
  readonly detail: string | null;
  readonly fieldErrors: FieldError[];
  readonly retryAfterSeconds: number | null;

  constructor(init: {
    status: number;
    title: string;
    detail?: string | null;
    fieldErrors?: FieldError[];
    retryAfterSeconds?: number | null;
  }) {
    super(init.detail ?? init.title);
    this.name = 'ApiError';
    this.status = init.status;
    this.title = init.title;
    this.detail = init.detail ?? null;
    this.fieldErrors = init.fieldErrors ?? [];
    this.retryAfterSeconds = init.retryAfterSeconds ?? null;
  }
}

const STATUS_TITLES: Record<number, string> = {
  0: 'Cannot reach the server',
  400: 'Bad request',
  401: 'Please sign in',
  403: 'Not allowed',
  404: 'Not found',
  409: 'Conflict',
  413: 'File too large',
  415: 'Unsupported file type',
  422: 'Request could not be processed',
  429: 'Too many requests',
  500: 'Something went wrong',
  503: 'Service unavailable',
};

function asString(value: unknown): string | null {
  return typeof value === 'string' && value.trim() !== '' ? value : null;
}

function readFieldErrors(body: Record<string, unknown>): FieldError[] {
  const result: FieldError[] = [];
  const errors = body['errors'] ?? body['fieldErrors'] ?? body['invalidParams'] ?? body['invalid-params'];
  if (Array.isArray(errors)) {
    for (const item of errors) {
      if (item && typeof item === 'object') {
        const e = item as Record<string, unknown>;
        const field = asString(e['field']) ?? asString(e['name']) ?? asString(e['pointer']) ?? 'request';
        const message = asString(e['message']) ?? asString(e['detail']) ?? asString(e['reason']) ?? 'is invalid';
        result.push({ field, message });
      } else if (typeof item === 'string') {
        result.push({ field: 'request', message: item });
      }
    }
  } else if (errors && typeof errors === 'object') {
    for (const [field, message] of Object.entries(errors as Record<string, unknown>)) {
      const text = Array.isArray(message) ? message.filter((m) => typeof m === 'string').join('; ') : asString(message);
      if (text) result.push({ field, message: text });
    }
  }
  return result;
}

/** Builds an ApiError from a response status and (possibly non-JSON) body text. */
export function problemFromBody(status: number, bodyText: string, retryAfter: string | null = null): ApiError {
  let body: Record<string, unknown> = {};
  if (bodyText) {
    try {
      const parsed: unknown = JSON.parse(bodyText);
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
        body = parsed as Record<string, unknown>;
      }
    } catch {
      // Not JSON (e.g. a proxy error page); fall back to the status title. The raw body is never shown.
    }
  }
  const retry = retryAfter && /^\d+$/.test(retryAfter) ? Number.parseInt(retryAfter, 10) : null;
  const fallbackTitle = STATUS_TITLES[status] ?? `Request failed (${status})`;
  return new ApiError({
    status,
    title: asString(body['title']) ?? fallbackTitle,
    detail: asString(body['detail']),
    fieldErrors: readFieldErrors(body),
    retryAfterSeconds: retry,
  });
}

export function networkError(): ApiError {
  return new ApiError({
    status: 0,
    title: STATUS_TITLES[0] ?? 'Network error',
    detail: 'Check your connection and that the Centsible API is running, then try again.',
  });
}

/** Normalises anything thrown into something displayable. */
export function toApiError(error: unknown): ApiError {
  if (error instanceof ApiError) return error;
  return new ApiError({ status: -1, title: 'Unexpected error', detail: 'Something went wrong in the app. Please try again.' });
}

/** Turns "rows[3].amount" or "/rows/3/amount" into a readable label. */
export function humanizeField(field: string): string {
  return field
    .replace(/^\//, '')
    .replace(/\//g, '.')
    .replace(/\[(\d+)\]/g, (_m, i: string) => ` row ${Number.parseInt(i, 10) + 1}`)
    .replace(/\.(\d+)\b/g, (_m, i: string) => ` row ${Number.parseInt(i, 10) + 1}`)
    .replace(/([a-z])([A-Z])/g, '$1 $2')
    .replace(/\./g, ' ')
    .trim()
    .toLowerCase();
}

/** Removes the first matching prefix (e.g. "event.") from an API field path. */
export function stripFieldPrefix(field: string, prefixes: readonly string[] = []): string {
  for (const prefix of prefixes) {
    if (field.startsWith(prefix)) return field.slice(prefix.length);
  }
  return field;
}

/**
 * Field errors from a 400 problem, keyed by field path (after stripping `prefixes`), so forms can show each message
 * next to its input. The first message per field wins. Anything that is not an ApiError gives an empty map.
 */
export function fieldErrorMap(error: unknown, prefixes: readonly string[] = []): Record<string, string> {
  const map: Record<string, string> = {};
  if (!(error instanceof ApiError)) return map;
  for (const fe of error.fieldErrors) {
    const key = stripFieldPrefix(fe.field, prefixes);
    if (!(key in map)) map[key] = fe.message;
  }
  return map;
}

/** Client-side errors first, then server field errors for the fields the form shows. */
export function mergeFieldErrors(
  client: Readonly<Record<string, string>>,
  error: unknown,
  fields: Readonly<Record<string, string>>,
  prefixes: readonly string[] = [],
): Record<string, string> {
  const server = fieldErrorMap(error, prefixes);
  const out: Record<string, string> = { ...client };
  for (const [formKey, apiField] of Object.entries(fields)) {
    const message = server[apiField];
    if (!out[formKey] && message) out[formKey] = message;
  }
  return out;
}
