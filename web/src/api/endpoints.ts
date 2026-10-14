import { api, apiRequest } from './client';
import { session } from './session';
import type {
  AccountResponse,
  BudgetResponse,
  ContributionRequest,
  ContributionResponse,
  CreateBudgetRequest,
  CreateGoalRequest,
  CreateLoanRequest,
  CreatePlanRequest,
  GoalResponse,
  LoanResponse,
  LoanStatusResponse,
  MabRequirementResponse,
  MabResponse,
  PlannedEventRequest,
  PlannedEventResponse,
  PlanResponse,
  PrepaymentRequest,
  PrepaymentResponse,
  RecurringExpenseResponse,
  SafeToSpendResponse,
  UpdateBudgetRequest,
  UpdateGoalRequest,
  UpdatePlannedEventRequest,
  UpdatePlanRequest,
  InstalmentResponse,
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
  CategoriesResponse,
  DismissResponse,
  EmailPreviewRequest,
  EmailPreviewResponse,
  GmailConnectResponse,
  GmailStatusResponse,
  GmailSyncResponse,
  PendingEmailResponse,
  ProposalResponse,
  ProposalStatus,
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
  search: ({ uncategorized, ...rest }: TransactionFilter) =>
    api<PageResponse<TransactionResponse>>('/api/transactions', {
      query: { ...rest, uncategorized: uncategorized ? 'true' : undefined },
    }),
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

  /**
   * Uploads a CSV or PDF statement for preview. `password` opens a protected PDF; it is only placed in this one
   * multipart body (never in a URL, log or cache) and the caller drops it as soon as the request is sent.
   */
  previewStatement(file: File, accountId: Uuid, format?: string, password?: string) {
    // Some systems give files no MIME type; the API only accepts CSV-like and PDF types.
    const fallbackType = /\.pdf$/i.test(file.name) ? 'application/pdf' : 'text/csv';
    const upload = file.type ? file : new File([file], file.name, { type: fallbackType });
    const form = new FormData();
    form.append('file', upload);
    form.append('accountId', accountId);
    if (format) form.append('format', format);
    if (password) form.append('password', password);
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

// ---------------------------------------------------------------- bank-alert emails and Gmail

export const emailImportApi = {
  pending: () => api<PendingEmailResponse[]>('/api/import/email/pending'),
  preview: (body: EmailPreviewRequest) =>
    api<EmailPreviewResponse>('/api/import/email/preview', { method: 'POST', body }),
  dismiss: (ids: Uuid[]) => api<DismissResponse>('/api/import/email/dismiss', { method: 'POST', body: { ids } }),
};

export const gmailApi = {
  status: () => api<GmailStatusResponse>('/api/gmail/status'),
  connect: () => api<GmailConnectResponse>('/api/gmail/connect', { method: 'POST' }),
  completeConnect: (code: string, state: string) =>
    api<GmailStatusResponse>('/api/gmail/connect/callback', { method: 'POST', body: { code, state } }),
  disconnect: () => api<void>('/api/gmail/connection', { method: 'DELETE' }),
  sync: () => api<GmailSyncResponse>('/api/gmail/sync', { method: 'POST' }),
};

// ---------------------------------------------------------------- categories

export const categoriesApi = {
  list: () => api<CategoriesResponse>('/api/categories'),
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

// ---------------------------------------------------------------- budgets and goals

export const budgetsApi = {
  list: (month: string) => api<BudgetResponse[]>('/api/budgets', { query: { month } }),
  create: (body: CreateBudgetRequest) => api<BudgetResponse>('/api/budgets', { method: 'POST', body }),
  update: (budgetId: Uuid, body: UpdateBudgetRequest) =>
    api<BudgetResponse>(`/api/budgets/${id(budgetId)}`, { method: 'PUT', body }),
  remove: (budgetId: Uuid) => api<void>(`/api/budgets/${id(budgetId)}`, { method: 'DELETE' }),
};

export const goalsApi = {
  list: (includeArchived = false) =>
    api<GoalResponse[]>('/api/goals', { query: { includeArchived: includeArchived ? 'true' : undefined } }),
  archive: (goalId: Uuid, expectedVersion: number) =>
    api<GoalResponse>(`/api/goals/${id(goalId)}/archive`, { method: 'POST', body: { expectedVersion } }),
  create: (body: CreateGoalRequest) => api<GoalResponse>('/api/goals', { method: 'POST', body }),
  update: (goalId: Uuid, body: UpdateGoalRequest) =>
    api<GoalResponse>(`/api/goals/${id(goalId)}`, { method: 'PUT', body }),
  contributions: (goalId: Uuid) => api<ContributionResponse[]>(`/api/goals/${id(goalId)}/contributions`),
  contribute: (goalId: Uuid, body: ContributionRequest, idempotencyKey: string) =>
    apiRequest<ContributionResponse>(`/api/goals/${id(goalId)}/contributions`, { method: 'POST', body, idempotencyKey }),
};

// ---------------------------------------------------------------- loans, MAB and insights

export const loansApi = {
  list: () => api<LoanResponse[]>('/api/loans'),
  get: (loanId: Uuid) => api<LoanResponse>(`/api/loans/${id(loanId)}`),
  schedule: (loanId: Uuid) => api<InstalmentResponse[]>(`/api/loans/${id(loanId)}/schedule`),
  status: (loanId: Uuid) => api<LoanStatusResponse>(`/api/loans/${id(loanId)}/status`),
  create: (body: CreateLoanRequest, idempotencyKey: string) =>
    apiRequest<LoanResponse>('/api/loans', { method: 'POST', body, idempotencyKey }),
  simulatePrepayment: (loanId: Uuid, body: PrepaymentRequest) =>
    api<PrepaymentResponse>(`/api/loans/${id(loanId)}/prepayment-simulations`, { method: 'POST', body }),
};

export const mabApi = {
  status: (accountId: Uuid, month?: string) => api<MabResponse>(`/api/accounts/${id(accountId)}/mab`, { query: { month } }),
  getRequirement: (accountId: Uuid) =>
    api<MabRequirementResponse>(`/api/accounts/${id(accountId)}/mab-requirement`),
  removeRequirement: (accountId: Uuid) =>
    api<void>(`/api/accounts/${id(accountId)}/mab-requirement`, { method: 'DELETE' }),
  setRequirement: (accountId: Uuid, requiredMab: string) =>
    api<MabRequirementResponse>(`/api/accounts/${id(accountId)}/mab-requirement`, {
      method: 'PUT',
      body: { requiredMab },
    }),
};

export const insightsApi = {
  safeToSpend: () => api<SafeToSpendResponse>('/api/safe-to-spend'),
  recurring: (lookbackDays?: number) =>
    api<RecurringExpenseResponse[]>('/api/recurring-expenses', { query: { lookbackDays } }),
};

// ---------------------------------------------------------------- planned events and plans

export const plansApi = {
  listEvents: (from: string, to: string) => api<PlannedEventResponse[]>('/api/planned-events', { query: { from, to } }),
  createEvent: (body: PlannedEventRequest) =>
    api<PlannedEventResponse>('/api/planned-events', { method: 'POST', body }),
  updateEvent: (eventId: Uuid, body: UpdatePlannedEventRequest) =>
    api<PlannedEventResponse>(`/api/planned-events/${id(eventId)}`, { method: 'PUT', body }),
  cancelEvent: (eventId: Uuid, expectedVersion: number) =>
    api<PlannedEventResponse>(`/api/planned-events/${id(eventId)}/cancellation`, {
      method: 'POST',
      body: { expectedVersion },
    }),
  list: (month?: string, includeDiscarded = false) =>
    api<PlanResponse[]>('/api/plans', { query: { month, includeDiscarded: includeDiscarded ? 'true' : undefined } }),
  create: (body: CreatePlanRequest) => api<PlanResponse>('/api/plans', { method: 'POST', body }),
  update: (planId: Uuid, body: UpdatePlanRequest) =>
    api<PlanResponse>(`/api/plans/${id(planId)}`, { method: 'PUT', body }),
  approve: (planId: Uuid, expectedVersion: number) =>
    api<PlanResponse>(`/api/plans/${id(planId)}/approval`, { method: 'POST', body: { expectedVersion } }),
  discard: (planId: Uuid, expectedVersion: number) =>
    api<PlanResponse>(`/api/plans/${id(planId)}/discard`, { method: 'POST', body: { expectedVersion } }),
};

// ---------------------------------------------------------------- proposals

export const proposalsApi = {
  list: (status?: ProposalStatus, limit = 50) =>
    api<ProposalResponse[]>('/api/proposals', { query: { status, limit } }),
  get: (proposalId: Uuid) => api<ProposalResponse>(`/api/proposals/${id(proposalId)}`),
  approve: (proposalId: Uuid) => api<ProposalResponse>(`/api/proposals/${id(proposalId)}/approval`, { method: 'POST' }),
  reject: (proposalId: Uuid) => api<ProposalResponse>(`/api/proposals/${id(proposalId)}/rejection`, { method: 'POST' }),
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
  budgets: ['budgets'] as const,
  budgetMonth: (month: string) => ['budgets', month] as const,
  goals: ['goals'] as const,
  goalList: (includeArchived: boolean) => ['goals', 'list', includeArchived] as const,
  goalContributions: (goalId: Uuid) => ['goals', 'contributions', goalId] as const,
  loans: ['loans'] as const,
  loanStatus: (loanId: Uuid) => ['loans', 'status', loanId] as const,
  mab: ['mab'] as const,
  mabStatus: (accountId: Uuid, month: string) => ['mab', accountId, month] as const,
  mabRequirement: (accountId: Uuid) => ['mab', accountId, 'requirement'] as const,
  safeToSpend: ['safe-to-spend'] as const,
  recurring: ['recurring'] as const,
  plannedEvents: ['planned-events'] as const,
  plannedEventRange: (from: string, to: string) => ['planned-events', from, to] as const,
  plans: ['plans'] as const,
  planMonth: (month: string) => ['plans', month] as const,
  planList: (month: string | undefined, includeDiscarded: boolean) => ['plans', 'list', month ?? 'all', includeDiscarded] as const,
  categories: ['categories'] as const,
  proposals: ['proposals'] as const,
  proposalList: (status: ProposalStatus | 'ALL') => ['proposals', status] as const,
  pendingEmails: ['import', 'email', 'pending'] as const,
  gmailStatus: ['gmail', 'status'] as const,
};
