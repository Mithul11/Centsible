/**
 * Shapes of the Centsible REST API (centsible-app DTO records). Amounts are always decimal strings.
 * Dates are ISO LocalDate strings ("2026-10-13"); timestamps are ISO instants in UTC.
 */

export type Uuid = string;
export type DecimalString = string;
export type LocalDate = string;
export type Instant = string;

// ---------------------------------------------------------------- auth (AuthDtos)

export interface TokenResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  refreshToken: string;
}

export interface UserResponse {
  id: Uuid;
  email: string;
  createdAt: Instant;
}

// ---------------------------------------------------------------- ledger (LedgerDtos)

export const USER_ACCOUNT_TYPES = ['BANK', 'CARD', 'CASH', 'WALLET'] as const;
export type AccountType = (typeof USER_ACCOUNT_TYPES)[number] | 'EXTERNAL';

export interface CreateAccountRequest {
  name: string;
  type: AccountType;
  currency?: string;
  openingBalance?: DecimalString;
  openingDate?: LocalDate;
}

export interface AccountResponse {
  id: Uuid;
  name: string;
  type: AccountType;
  currency: string;
  balance: DecimalString | null;
  balanceAvailable: boolean;
  createdAt: Instant;
  version: number;
}

export const RECORDABLE_KINDS = ['EXPENSE', 'INCOME', 'TRANSFER'] as const;
export type TransactionKind = (typeof RECORDABLE_KINDS)[number] | 'OPENING_BALANCE';

export interface SplitRequest {
  amount: DecimalString;
  category?: string | null;
  note?: string | null;
}

export interface RecordTransactionRequest {
  kind: TransactionKind;
  accountId: Uuid;
  toAccountId?: Uuid;
  amount: DecimalString;
  currency?: string;
  date: LocalDate;
  description?: string;
  category?: string;
  tags?: string[];
  splits?: SplitRequest[];
}

export interface UpdateTransactionDetailsRequest {
  version: number;
  currency?: string;
  description?: string | null;
  category?: string | null;
  tags?: string[];
  splits?: SplitRequest[];
}

export interface ReverseTransactionRequest {
  date?: LocalDate;
  reason?: string;
}

export interface SplitResponse {
  amount: DecimalString;
  category: string | null;
  note: string | null;
}

export interface TransactionResponse {
  id: Uuid;
  kind: TransactionKind;
  accountId: Uuid;
  toAccountId: Uuid | null;
  amount: DecimalString;
  currency: string;
  date: LocalDate;
  description: string | null;
  category: string | null;
  tags: string[] | null;
  splits: SplitResponse[] | null;
  reversesTransactionId: Uuid | null;
  reversedByTransactionId: Uuid | null;
  createdAt: Instant;
  updatedAt: Instant;
  version: number;
  /** Where the transaction came from (audit trail). */
  source: TransactionSource | null;
}

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface TransactionFilter {
  from?: LocalDate;
  to?: LocalDate;
  category?: string;
  accountId?: Uuid;
  minAmount?: DecimalString;
  maxAmount?: DecimalString;
  currency?: string;
  /** Only transactions (or splits) without a category. */
  uncategorized?: boolean;
  /** Case-insensitive literal substring of the description, at most 100 characters. */
  q?: string;
  page: number;
  size: number;
}

// ---------------------------------------------------------------- import (ImportDtos)

export type TransactionDirection = 'DEBIT' | 'CREDIT';
export type TransactionSource = 'MANUAL' | 'CHAT' | 'CSV' | 'PDF' | 'EMAIL' | 'RECEIPT' | 'AGGREGATOR' | 'SEED';
export type DuplicateStatus = 'NONE' | 'DUPLICATE' | 'DUPLICATE_IN_BATCH' | 'POSSIBLE_DUPLICATE';
export type CategorySource = 'RULE' | 'AGENT';
export type InjectionFlag =
  | 'INSTRUCTION_OVERRIDE'
  | 'ROLE_REASSIGNMENT'
  | 'ROLE_MARKER'
  | 'EMBEDDED_URL'
  | 'ACTION_REQUEST';
export type ConfirmStatus = 'CREATED' | 'ALREADY_CONFIRMED' | 'SKIPPED_DUPLICATE';

export interface FormatResponse {
  id: string;
  name: string;
}

export interface PreviewRowResponse {
  lineNumber: number;
  date: LocalDate;
  amount: DecimalString;
  currency: string;
  direction: TransactionDirection;
  description: string | null;
  reference: string | null;
  duplicate: DuplicateStatus;
  suggestedCategory: string | null;
  categorySource: CategorySource | null;
  flags: InjectionFlag[];
}

export interface RowErrorResponse {
  lineNumber: number;
  message: string;
}

export interface PreviewSummary {
  rows: number;
  errors: number;
  duplicates: number;
  possibleDuplicates: number;
  flagged: number;
}

export interface PreviewResponse {
  formatId: string | null;
  accountId: Uuid;
  source: TransactionSource;
  rows: PreviewRowResponse[];
  errors: RowErrorResponse[];
  summary: PreviewSummary;
}

export interface ManualRowRequest {
  date: LocalDate;
  amount: DecimalString;
  direction: TransactionDirection;
  description: string;
  reference?: string;
}

export interface ConfirmRowRequest {
  date: LocalDate;
  amount: DecimalString;
  direction: TransactionDirection;
  description: string | null;
  reference: string | null;
  category: string | null;
}

export interface StatementConfirmRequest {
  accountId: Uuid;
  rows: ConfirmRowRequest[];
  /** CSV (default), PDF or EMAIL: whatever the preview reported. */
  source?: 'CSV' | 'PDF' | 'EMAIL';
}

export interface EntriesConfirmRequest {
  accountId: Uuid;
  source: 'MANUAL' | 'CHAT';
  rows: ConfirmRowRequest[];
}

export interface ConfirmedRowResponse {
  index: number;
  status: ConfirmStatus;
  transactionId: Uuid | null;
}

export interface ConfirmResponse {
  accountId: Uuid;
  source: TransactionSource;
  created: number;
  alreadyConfirmed: number;
  skippedDuplicates: number;
  rows: ConfirmedRowResponse[];
}

// ---------------------------------------------------------------- categorization

export type RuleMatchType = 'CONTAINS' | 'REGEX';
export type RuleOrigin = 'USER' | 'CORRECTION';

export interface CreateRuleRequest {
  matchType?: RuleMatchType;
  pattern: string;
  category: string;
  priority?: number;
}

export interface RuleResponse {
  id: Uuid;
  matchType: RuleMatchType;
  pattern: string;
  category: string;
  priority: number;
  origin: RuleOrigin;
  createdAt: Instant;
  version: number;
}

export interface CategoryCorrectionRequest {
  version: number;
  category: string;
  createRule?: boolean;
}

export interface CorrectionResponse {
  transactionId: Uuid;
  category: string;
  version: number;
  rule: RuleResponse | null;
}

// ---------------------------------------------------------------- personal access tokens (PatDtos)

export const ALL_SCOPES = [
  'txn:read',
  'txn:write',
  'budget:read',
  'budget:write',
  'plan:write',
  'import:run',
  'loan:read',
  'deals:search',
] as const;
export type ScopeValue = (typeof ALL_SCOPES)[number];

export interface CreateTokenRequest {
  name: string;
  scopes: string[];
  expiresInDays: number;
}

export interface CreatedTokenResponse {
  id: Uuid;
  name: string;
  token: string;
  scopes: string[];
  expiresAt: Instant;
}

export interface TokenSummaryResponse {
  id: Uuid;
  name: string;
  tokenPrefix: string;
  scopes: string[];
  createdAt: Instant;
  expiresAt: Instant;
  lastUsedAt: Instant | null;
  revoked: boolean;
}

// ---------------------------------------------------------------- planning (PlanningDtos)

/** "2026-10" (yyyy-MM). */
export type YearMonthString = string;

export type BudgetAlert = 'NONE' | 'NEAR_LIMIT' | 'LIMIT_REACHED';

export interface CreateBudgetRequest {
  category: string;
  month: YearMonthString;
  amount: DecimalString;
  fixedCost: boolean;
}

export interface UpdateBudgetRequest {
  expectedVersion: number;
  amount: DecimalString;
  fixedCost: boolean;
}

export interface BudgetResponse {
  id: Uuid;
  category: string;
  month: YearMonthString;
  currency: string;
  fixedCost: boolean;
  budgeted: DecimalString;
  spent: DecimalString;
  remaining: DecimalString;
  /** spent / budget * 100 at 2 decimals, computed by the API. */
  percentUsed: DecimalString;
  alert: BudgetAlert;
  overBudget: boolean;
  version: number;
}

export type GoalStatus = 'IN_PROGRESS' | 'ACHIEVED' | 'OVERDUE';

export interface CreateGoalRequest {
  name: string;
  targetAmount: DecimalString;
  currency?: string;
  targetDate: LocalDate;
}

export interface UpdateGoalRequest {
  expectedVersion: number;
  name: string;
  targetAmount: DecimalString;
  targetDate: LocalDate;
}

export interface ContributionRequest {
  /** Signed: negative for a withdrawal. */
  amount: DecimalString;
  date?: LocalDate;
  note?: string;
}

export interface ContributionResponse {
  id: Uuid;
  goalId: Uuid;
  amount: DecimalString;
  currency: string;
  date: LocalDate;
  note: string | null;
  createdAt: Instant;
}

export interface GoalResponse {
  id: Uuid;
  name: string;
  currency: string;
  targetAmount: DecimalString;
  targetDate: LocalDate;
  saved: DecimalString;
  remaining: DecimalString;
  percentSaved: DecimalString;
  monthsRemaining: number;
  requiredMonthly: DecimalString;
  contributedThisMonth: DecimalString;
  stillToSaveThisMonth: DecimalString;
  status: GoalStatus;
  createdAt: Instant;
  version: number;
  archived: boolean;
  archivedAt: Instant | null;
}

export interface CreateLoanRequest {
  name: string;
  principal: DecimalString;
  currency?: string;
  annualRatePercent: string;
  tenureMonths: number;
  firstDueDate: LocalDate;
  accountId?: Uuid;
}

export interface LoanResponse {
  id: Uuid;
  name: string;
  currency: string;
  principal: DecimalString;
  annualRatePercent: string;
  tenureMonths: number;
  firstDueDate: LocalDate;
  emi: DecimalString;
  accountId: Uuid | null;
  totalInterest: DecimalString;
  totalPayable: DecimalString;
  version: number;
}

export type InstalmentStatus = 'PAID' | 'UPCOMING' | 'DUE' | 'MISSED';

export interface InstalmentResponse {
  number: number;
  dueDate: LocalDate;
  openingBalance: DecimalString;
  payment: DecimalString;
  principal: DecimalString;
  interest: DecimalString;
  closingBalance: DecimalString;
  /** Null on the plain schedule endpoint; set on the status endpoint. */
  status: InstalmentStatus | null;
  matchedTransactionId: Uuid | null;
}

export interface LoanStatusResponse {
  loan: LoanResponse;
  asOf: LocalDate;
  scheduledOutstanding: DecimalString;
  instalmentsDue: number;
  instalmentsPaid: number;
  warnings: string[];
  instalments: InstalmentResponse[];
}

export interface PrepaymentRequest {
  amount: DecimalString;
  afterInstalment?: number;
}

export interface PrepaymentResponse {
  outstandingBefore: DecimalString;
  appliedPrepayment: DecimalString;
  emi: DecimalString;
  baselineMonths: number;
  baselineInterest: DecimalString;
  newMonths: number;
  newInterest: DecimalString;
  interestSaved: DecimalString;
  monthsSaved: number;
}

export type MabStatus = 'ALREADY_SECURED' | 'ON_TRACK' | 'AT_RISK' | 'MET' | 'MISSED';

export interface MabRequirementRequest {
  requiredMab: DecimalString;
}

export interface MabRequirementResponse {
  accountId: Uuid;
  requiredMab: DecimalString;
  version: number;
}

export interface DailyClosingResponse {
  date: LocalDate;
  balance: DecimalString;
  isFinal: boolean;
}

export interface MabResponse {
  accountId: Uuid;
  accountName: string;
  month: YearMonthString;
  asOf: LocalDate;
  requiredMab: DecimalString;
  daysInMonth: number;
  closedDays: number;
  daysRemaining: number;
  sumOfClosingBalancesSoFar: DecimalString;
  currentBalance: DecimalString;
  currentAverage: DecimalString | null;
  projectedAverage: DecimalString | null;
  requiredDailyBalance: DecimalString | null;
  shortfallToday: DecimalString | null;
  status: MabStatus | string;
  dailyClosings: DailyClosingResponse[];
}

export interface RecurringExpenseResponse {
  key: string;
  category: string | null;
  occurrences: number;
  firstDate: LocalDate;
  lastDate: LocalDate;
  lastAmount: DecimalString;
  typicalAmount: DecimalString;
  nextExpectedDate: LocalDate | null;
  nextExpectedAmount: DecimalString | null;
  currency: string;
  transactionIds: Uuid[];
}

export type SafeToSpendStatus = 'OK' | 'ZERO' | 'SHORTFALL';

export interface SafeToSpendResponse {
  today: LocalDate;
  daysRemaining: number;
  currency: string;
  availableBalance: DecimalString;
  upcomingEmis: DecimalString;
  mabReserve: DecimalString;
  remainingFixedCosts: DecimalString;
  savingsGoal: DecimalString;
  spendableThisMonth: DecimalString;
  perDay: DecimalString;
  status: SafeToSpendStatus | string;
  shortfall: boolean;
  includedAccounts: Uuid[];
}

export const PLANNED_EVENT_KINDS = ['EXPENSE', 'INCOME'] as const;
export type PlannedEventKind = (typeof PLANNED_EVENT_KINDS)[number];
export type PlannedEventStatus = 'PLANNED' | 'CANCELLED';

export interface PlannedEventRequest {
  title: string;
  kind: PlannedEventKind;
  amount: DecimalString;
  currency?: string;
  date: LocalDate;
  category?: string;
  note?: string;
}

export interface UpdatePlannedEventRequest {
  expectedVersion: number;
  event: PlannedEventRequest;
}

export interface VersionRequest {
  expectedVersion: number;
}

export interface PlannedEventResponse {
  id: Uuid;
  title: string;
  kind: PlannedEventKind;
  amount: DecimalString;
  currency: string;
  date: LocalDate;
  category: string | null;
  note: string | null;
  status: PlannedEventStatus;
  createdAt: Instant;
  updatedAt: Instant;
  version: number;
}

export const PLAN_LINE_KINDS = ['INCOME', 'EXPENSE', 'SAVING'] as const;
export type PlanLineKind = (typeof PLAN_LINE_KINDS)[number];
export type PlanStatus = 'DRAFT' | 'APPROVED' | 'DISCARDED';

export interface PlanLine {
  kind: PlanLineKind;
  category: string;
  amount: DecimalString;
}

export interface CreatePlanRequest {
  month: YearMonthString;
  note?: string;
  lines: PlanLine[];
}

export interface UpdatePlanRequest {
  expectedVersion: number;
  note?: string;
  lines: PlanLine[];
}

export interface PlanResponse {
  id: Uuid;
  month: YearMonthString;
  status: PlanStatus;
  note: string | null;
  currency: string;
  lines: PlanLine[];
  totalIncome: DecimalString;
  totalExpense: DecimalString;
  totalSaving: DecimalString;
  /** income - expense - saving; may be negative. */
  net: DecimalString;
  createdAt: Instant;
  updatedAt: Instant;
  approvedAt: Instant | null;
  version: number;
}

/** Body for endpoints whose version check is optional (goal archive, plan discard). */
export interface OptionalVersionRequest {
  expectedVersion?: number;
}

// ---------------------------------------------------------------- categories (CategoryController)

export interface CategoriesResponse {
  categories: string[];
}

// ---------------------------------------------------------------- proposals (ProposalResponse)

export const PROPOSAL_STATUSES = ['PENDING', 'APPROVED', 'REJECTED'] as const;
export type ProposalStatus = (typeof PROPOSAL_STATUSES)[number];
export type ProposalKind = 'PLANNED_EVENT' | 'CATEGORY_CORRECTIONS' | 'MONTHLY_PLAN';

export interface PlannedEventProposalPayload {
  title: string;
  kind: PlannedEventKind;
  /** INR decimal string. */
  amount: DecimalString;
  date: LocalDate;
  category: string | null;
  note: string | null;
}

export interface CategoryCorrectionItem {
  transactionId: Uuid;
  expectedVersion: number;
  previousCategory: string | null;
  category: string;
}

export interface CategoryCorrectionsProposalPayload {
  items: CategoryCorrectionItem[];
}

export interface MonthlyPlanProposalPayload {
  month: YearMonthString;
  note: string | null;
  /** INR amounts. The payload carries no totals; they are computed when the draft plan is created. */
  lines: PlanLine[];
}

export interface ProposalResponse {
  id: Uuid;
  /** A newer server may send kinds this app does not know; those are shown but cannot be approved here. */
  kind: ProposalKind | string;
  status: ProposalStatus;
  payload: unknown;
  createdByAgent: string | null;
  createdAt: Instant;
  decidedAt: Instant | null;
  /** What approval created (planned event or draft plan ID). */
  appliedRef: Uuid | null;
  version: number;
}

// ---------------------------------------------------------------- chat (ChatDtos)

export type ChatRole = 'USER' | 'ASSISTANT';

export interface ChatHistoryTurn {
  role: ChatRole;
  content: string;
}

export interface ChatRequest {
  message: string;
  history?: ChatHistoryTurn[];
}

/** Server limits (ChatHistory). */
export const CHAT_MAX_MESSAGE_CHARS = 2000;
export const CHAT_MAX_HISTORY_TURNS = 10;

// ---------------------------------------------------------------- email alerts and Gmail

export type AlertKind = 'DEBIT' | 'CREDIT' | 'EMI_DEBIT' | 'BALANCE';

export interface PendingEmailResponse {
  id: Uuid;
  bank: string;
  kind: AlertKind | string;
  accountLast4: string | null;
  date: LocalDate;
  amount: DecimalString;
  currency: string;
  /** Null for balance alerts, which can only be dismissed. */
  direction: TransactionDirection | null;
  description: string | null;
  reference: string | null;
  flags: InjectionFlag[];
  receivedAt: Instant;
}

export interface EmailPreviewRequest {
  accountId: Uuid;
  ids?: Uuid[];
}

export interface EmailPreviewResponse {
  preview: PreviewResponse;
  /** The pending import behind each preview row, in the same order. */
  pendingIds: Uuid[];
}

export interface DismissResponse {
  dismissed: number;
}

export interface GmailStatusResponse {
  enabled: boolean;
  connected: boolean;
  connectedAt: Instant | null;
  lastFetchedAt: Instant | null;
}

export interface GmailConnectResponse {
  authorizationUrl: string;
}

export interface GmailSyncResponse {
  queued: number;
  alreadyQueued: number;
  unreadable: number;
}
