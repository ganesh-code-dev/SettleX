// Types mirror the backend REST API. All monetary values are integers in the
// smallest currency unit (paise for INR): 1 rupee = 100 paise.

export type Role = 'USER' | 'GROUP_ADMIN';
export type MemberRole = 'ADMIN' | 'MEMBER';
export type SplitType = 'EQUAL' | 'EXACT' | 'PERCENTAGE' | 'SHARES';
export type ExpenseCategory =
  | 'FOOD'
  | 'TRANSPORT'
  | 'ACCOMMODATION'
  | 'UTILITIES'
  | 'ENTERTAINMENT'
  | 'SHOPPING'
  | 'HEALTH'
  | 'TRAVEL'
  | 'OTHER';
export type ExpenseStatus = 'ACTIVE' | 'REVERSED';
export type SettlementStatus = 'PENDING' | 'CONFIRMED' | 'CANCELLED';
export type SettlementAlgorithm = 'GREEDY' | 'EXACT';
export type AlgorithmPreference = 'AUTO' | 'GREEDY' | 'EXACT';
export type PaymentMethod = 'CASH' | 'UPI' | 'BANK_TRANSFER' | 'CARD' | 'OTHER';
export type TransferStatus = 'PENDING' | 'CONFIRMED';

export interface FieldError {
  field: string;
  message: string;
}

export interface ApiErrorPayload {
  timestamp: string;
  status: number;
  error: string;
  code: string;
  message: string;
  path: string;
  fieldErrors?: FieldError[];
}

export interface UserResponse {
  id: number;
  name: string;
  email: string;
  role: Role;
  currency: string;
  createdAt: string;
}

export interface RegisterRequest {
  name: string;
  email: string;
  password: string;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: string;
  expiresInSeconds: number;
  user: UserResponse;
}

export interface UpdateProfileRequest {
  name: string;
  currency?: string;
}

export interface MemberResponse {
  userId: number;
  name: string;
  email: string;
  memberRole: MemberRole;
  joinedAt: string;
}

export interface GroupResponse {
  id: number;
  name: string;
  description: string | null;
  currency: string;
  createdBy: number;
  createdByName: string;
  myRole: MemberRole;
  memberCount: number;
  totalExpenseMinor: number;
  myNetBalanceMinor: number;
  pendingSettlementId: number | null;
  createdAt: string;
  updatedAt: string;
}

export interface MemberBalance {
  userId: number;
  name: string;
  email: string;
  paidMinor: number;
  shareMinor: number;
  netBalanceMinor: number;
  status: 'OWES' | 'IS_OWED' | 'SETTLED';
}

export interface GroupBalancesResponse {
  groupId: number;
  currency: string;
  totalExpenseMinor: number;
  expenseCount: number;
  totalOutstandingMinor: number;
  balances: MemberBalance[];
}

export interface GroupDetailResponse {
  id: number;
  name: string;
  description: string | null;
  currency: string;
  createdBy: number;
  createdByName: string;
  myRole: MemberRole;
  memberCount: number;
  pendingSettlementId: number | null;
  createdAt: string;
  updatedAt: string;
  members: MemberResponse[];
  balances: GroupBalancesResponse;
}

export interface CreateGroupRequest {
  name: string;
  description?: string;
  currency: string;
}

export interface UpdateGroupRequest {
  name: string;
  description?: string;
}

export interface PayerView {
  userId: number;
  name: string;
  amountMinor: number;
}

export interface SplitView {
  userId: number;
  name: string;
  shareMinor: number;
  percentageBp: number | null;
  sharesUnits: number | null;
}

export interface ExpenseResponse {
  id: number;
  groupId: number;
  groupName: string;
  description: string;
  amountMinor: number;
  currency: string;
  category: ExpenseCategory;
  expenseDate: string;
  splitType: SplitType;
  status: ExpenseStatus;
  revision: number;
  createdBy: number;
  createdByName: string;
  createdAt: string;
  updatedAt: string;
  reversedAt: string | null;
  reversedBy: number | null;
  reversalReason: string | null;
  payers: PayerView[];
  splits: SplitView[];
}

export interface PayerInput {
  userId: number;
  amountMinor: number;
}

export interface SplitInput {
  userId: number;
  amountMinor?: number;
  percentageBp?: number;
  sharesUnits?: number;
}

export interface CreateExpenseRequest {
  description: string;
  amountMinor: number;
  currency: string;
  category: ExpenseCategory;
  expenseDate: string;
  splitType: SplitType;
  payers: PayerInput[];
  participants: SplitInput[];
}

export interface UpdateExpenseRequest extends CreateExpenseRequest {
  correctionReason: string;
}

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  last: boolean;
}

export interface ExpenseQuery {
  page?: number;
  size?: number;
  sort?: string;
  direction?: 'asc' | 'desc';
  status?: ExpenseStatus | '';
  category?: ExpenseCategory | '';
  from?: string;
  to?: string;
  q?: string;
}

export interface TransferResponse {
  id: number;
  fromUserId: number;
  fromUserName: string;
  toUserId: number;
  toUserName: string;
  amountMinor: number;
  status: TransferStatus;
}

export interface PaymentRecordResponse {
  id: number;
  transferId: number;
  payerId: number;
  payerName: string;
  payeeId: number;
  payeeName: string;
  amountMinor: number;
  currency: string;
  paymentMethod: PaymentMethod;
  reference: string | null;
  externallyVerified: boolean;
  recordedBy: number;
  recordedAt: string;
}

export interface SettlementResponse {
  id: number;
  groupId: number;
  status: SettlementStatus;
  algorithm: SettlementAlgorithm;
  currency: string;
  totalAmountMinor: number;
  transferCount: number;
  createdBy: number;
  createdByName: string;
  createdAt: string;
  confirmedBy: number | null;
  confirmedAt: string | null;
  transfers: TransferResponse[];
  paymentRecords: PaymentRecordResponse[];
}

export interface ConfirmSettlementRequest {
  paymentMethod: PaymentMethod;
  reference?: string;
}

export interface AuditLogResponse {
  id: number;
  groupId: number | null;
  entityType: string;
  entityId: number;
  action: string;
  actorId: number | null;
  actorName: string | null;
  details: string;
  createdAt: string;
}

export interface CategoryItem {
  category: ExpenseCategory;
  amountMinor: number;
  expenseCount: number;
  shareBps: number;
}

export interface MonthItem {
  month: string;
  amountMinor: number;
}

export interface MemberSpendItem {
  userId: number;
  name: string;
  paidMinor: number;
  shareMinor: number;
  netBalanceMinor: number;
}

export interface SettlementSummary {
  id: number;
  status: SettlementStatus;
  algorithm: SettlementAlgorithm;
  currency: string;
  totalAmountMinor: number;
  transferCount: number;
  createdAt: string;
  confirmedAt: string | null;
}

export interface GroupAnalyticsResponse {
  groupId: number;
  groupName: string;
  currency: string;
  totalExpenseMinor: number;
  activeExpenseCount: number;
  memberCount: number;
  averageExpenseMinor: number;
  largestExpenseMinor: number;
  categoryBreakdown: CategoryItem[];
  monthlySpending: MonthItem[];
  memberSpending: MemberSpendItem[];
  settlements: SettlementSummary[];
}

export interface GroupCard {
  id: number;
  name: string;
  currency: string;
  memberCount: number;
  totalExpenseMinor: number;
  myNetBalanceMinor: number;
  pendingSettlementId: number | null;
  lastActivityAt: string;
}

export interface RecentExpenseItem {
  id: number;
  groupId: number;
  groupName: string;
  description: string;
  amountMinor: number;
  currency: string;
  category: ExpenseCategory;
  expenseDate: string;
  paidByNames: string[];
  myShareMinor: number;
  paidByMe: boolean;
}

export interface PendingSettlementItem {
  id: number;
  groupId: number;
  groupName: string;
  currency: string;
  transferCount: number;
  totalAmountMinor: number;
  createdAt: string;
}

export interface CurrencyOverview {
  currency: string;
  groupCount: number;
  totalExpenseMinor: number;
  youOweMinor: number;
  youAreOwedMinor: number;
  netBalanceMinor: number;
}

export interface DashboardResponse {
  defaultCurrency: string;
  overview: CurrencyOverview;
  otherCurrencies: CurrencyOverview[];
  groups: GroupCard[];
  recentExpenses: RecentExpenseItem[];
  categoryBreakdown: CategoryItem[];
  monthlySpending: MonthItem[];
  pendingSettlements: PendingSettlementItem[];
}

export interface MessageResponse {
  message: string;
}
