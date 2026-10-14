import { describe, expect, it } from 'vitest';
import { ApiError, fieldErrorMap, humanizeField, mergeFieldErrors, problemFromBody, stripFieldPrefix, toApiError } from './problem';

describe('problemFromBody', () => {
  it('reads RFC 7807 title and detail', () => {
    const e = problemFromBody(
      409,
      JSON.stringify({ type: 'about:blank', title: 'Conflict', status: 409, detail: 'Reload and try again.' }),
    );
    expect(e).toBeInstanceOf(ApiError);
    expect(e.status).toBe(409);
    expect(e.title).toBe('Conflict');
    expect(e.detail).toBe('Reload and try again.');
    expect(e.message).toBe('Reload and try again.');
  });

  it('reads field errors from an errors array or a map', () => {
    const arr = problemFromBody(
      400,
      JSON.stringify({ title: 'Bad Request', errors: [{ field: 'amount', message: 'must be a decimal string' }] }),
    );
    expect(arr.fieldErrors).toEqual([{ field: 'amount', message: 'must be a decimal string' }]);
    const map = problemFromBody(400, JSON.stringify({ title: 'Bad Request', fieldErrors: { name: 'must not be blank' } }));
    expect(map.fieldErrors).toEqual([{ field: 'name', message: 'must not be blank' }]);
  });

  it('falls back to a status title for non-JSON bodies and never shows the raw body', () => {
    const e = problemFromBody(502, '<html>Bad gateway</html>');
    expect(e.title).toBe('Request failed (502)');
    expect(e.detail).toBeNull();
    expect(problemFromBody(404, '').title).toBe('Not found');
  });

  it('reads Retry-After seconds', () => {
    expect(problemFromBody(429, '{}', '30').retryAfterSeconds).toBe(30);
    expect(problemFromBody(429, '{}', 'soon').retryAfterSeconds).toBeNull();
  });

  it('wraps unknown errors', () => {
    expect(toApiError(new TypeError('x')).title).toBe('Unexpected error');
  });
});

describe('humanizeField', () => {
  it('makes paths readable', () => {
    expect(humanizeField('rows[2].amount')).toBe('rows row 3 amount');
    expect(humanizeField('openingBalance')).toBe('opening balance');
    expect(humanizeField('/rows/0/date')).toBe('rows row 1 date');
  });
});

describe('field error helpers', () => {
  const error = problemFromBody(
    400,
    JSON.stringify({
      title: 'Bad Request',
      errors: [
        { field: 'event.amount', message: 'must be positive' },
        { field: 'event.amount', message: 'second message' },
        { field: 'lines[1].category', message: 'must not be blank' },
      ],
    }),
  );

  it('keys messages by field after stripping prefixes', () => {
    expect(fieldErrorMap(error, ['event.'])).toEqual({ amount: 'must be positive', 'lines[1].category': 'must not be blank' });
    expect(stripFieldPrefix('event.title', ['event.'])).toBe('title');
    expect(fieldErrorMap(new Error('x'))).toEqual({});
  });

  it('merges server errors under client errors', () => {
    expect(mergeFieldErrors({ title: 'Enter a title.' }, error, { title: 'title', amount: 'amount' }, ['event.'])).toEqual({
      title: 'Enter a title.',
      amount: 'must be positive',
    });
  });
});
