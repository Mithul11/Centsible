import { api, apiRequest } from './client';
import { session } from './session';
import type {
  AccountResponse,
  CategoryCorrectionRequest,
  ConfirmResponse,
  CorrectionResponse,
  CreateAccountRequest,
  CreatedTokenResponse,
  CreateRuleRequest,
  CreateTokenRequest,
  EntriesConfirmRequest,
  FormatResponse,
  ManualRowRequest,
  PageResponse,
  PreviewResponse,
  RecordTransactionRequest,
  ReverseTransactionRequest,
  RuleResponse,
  StatementConfirmRequest,
  TokenResponse,
  TokenSummaryResponse,
  TransactionFilter,
  TransactionResponse,
  UpdateTransactionDetailsRequest,
  UserResponse,
  Uuid,
} from './types';

const id = (value: Uuid) => encodeURIComponent(value);

// ---------------------------------------------------------------- auth

export const authApi = {
  signup: (email: string, password: string) =>
    api<UserResponse>('/api/auth/signup', { method: 'POST', body: { email, password }, auth: false }),

  async login(email: string, password: string): Promise<void> {
    const tokens = await api<TokenResponse>('/api/auth/login', {
      method: 'POST',
      body: { email, password },
      auth: false,
    });
    session.set({ accessToken: tokens.accessToken, refreshToken: tokens.refreshToken });
  },

  /** Revokes the refresh token on the server, then forgets the session locally whatever the outcome. */
  async logout(): Promise<void> {
    const refreshToken = session.refreshToken();
    try {
      if (refreshToken) {
        await api<void>('/api/auth/logout', { method: 'POST', body: { refreshToken } });
      }
    } finally {
      session.clear();
    }
  },

  me: () => api<UserResponse>('/api/me'),
};

// ---------------------------------------------------------------- accounts and transactions

export const accountsApi = {
  list: () => api<AccountResponse[]>('/api/accounts'),
  get: (accountId: Uuid, asOf?: string) => api<AccountResponse>(`/api/accounts/${id(accountId)}`, { query: { asOf } }),
  create: (body: CreateAccountRequest, idempotencyKey: string) =>
    apiRequest<AccountResponse>('/api/accounts', { method: 'POST', body, idempotencyKey }),
};

export const transactionsApi = {
  search: (filter: TransactionFilter) =>
    api<PageResponse<TransactionResponse>>('/api/transactions', { query: { ...filter } }),
  get: (transactionId: Uuid) => api<TransactionResponse>(`/api/transactions/${id(transactionId)}`),
  record: (body: RecordTransactionRequest, idempotencyKey: string) =>
    apiRequest<TransactionResponse>('/api/transactions', { method: 'POST', body, idempotencyKey }),
  updateDetails: (transactionId: Uuid, body: UpdateTransactionDetailsRequest) =>
    api<TransactionResponse>(`/api/transactions/${id(transactionId)}/details`, { method: 'PUT', body }),
  reverse: (transactionId: Uuid, body: ReverseTransactionRequest, idempotencyKey: string) =>
    apiRequest<TransactionResponse>(`/api/transactions/${id(transactionId)}/reversal`, {
      method: 'POST',
      body,
      idempotencyKey,
    }),
  correctCategory: (transactionId: Uuid, body: CategoryCorrectionRequest) =>
    api<CorrectionResponse>(`/api/transactions/${id(transactionId)}/category`, { method: 'POST', body }),
};

// ---------------------------------------------------------------- import

export const importApi = {
  formats: () => api<FormatResponse[]>('/api/import/formats'),

  previewStatement(file: File, accountId: Uuid, format?: string) {
    // Some systems give .csv files no MIME type; the API only accepts CSV-like types.
    const upload = file.type ? file : new File([file], file.name, { type: 'text/csv' });
    const form = new FormData();
    form.append('file', upload);
    form.append('accountId', accountId);
    if (format) form.append('format', format);
    return api<PreviewResponse>('/api/import/statements/preview', { method: 'POST', body: form });
  },

  confirmStatement: (body: StatementConfirmRequest, idempotencyKey: string) =>
    apiRequest<ConfirmResponse>('/api/import/statements/confirm', { method: 'POST', body, idempotencyKey }),

  previewChat: (accountId: Uuid, text: string) =>
    api<PreviewResponse>('/api/import/chat/preview', { method: 'POST', body: { accountId, text } }),

  previewManual: (accountId: Uuid, rows: ManualRowRequest[]) =>
    api<PreviewResponse>('/api/import/manual/preview', { method: 'POST', body: { accountId, rows } }),

  confirmEntries: (body: EntriesConfirmRequest, idempotencyKey: string) =>
    apiRequest<ConfirmResponse>('/api/import/entries/confirm', { method: 'POST', body, idempotencyKey }),
};

// ---------------------------------------------------------------- categorization rules

export const rulesApi = {
  list: () => api<RuleResponse[]>('/api/categorization/rules'),
  create: (body: CreateRuleRequest) => api<RuleResponse>('/api/categorization/rules', { method: 'POST', body }),
  remove: (ruleId: Uuid) => api<void>(`/api/categorization/rules/${id(ruleId)}`, { method: 'DELETE' }),
};

// ---------------------------------------------------------------- personal access tokens

export const tokensApi = {
  list: () => api<TokenSummaryResponse[]>('/api/tokens'),
  create: (body: CreateTokenRequest) => api<CreatedTokenResponse>('/api/tokens', { method: 'POST', body }),
  revoke: (tokenId: Uuid) => api<void>(`/api/tokens/${id(tokenId)}`, { method: 'DELETE' }),
};

/** TanStack Query keys. */
export const queryKeys = {
  me: ['me'] as const,
  accounts: ['accounts'] as const,
  transactions: ['transactions'] as const,
  transactionSearch: (filter: TransactionFilter) => ['transactions', 'search', filter] as const,
  transaction: (transactionId: Uuid) => ['transactions', 'detail', transactionId] as const,
  formats: ['import', 'formats'] as const,
  rules: ['rules'] as const,
  tokens: ['tokens'] as const,
};
