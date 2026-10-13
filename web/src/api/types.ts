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
