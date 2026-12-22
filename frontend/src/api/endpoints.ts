import { apiRequest, newIdempotencyKey } from './client';
import type {
  AuditLogResponse,
  AuthResponse,
  ConfirmSettlementRequest,
  CreateExpenseRequest,
  CreateGroupRequest,
  DashboardResponse,
  ExpenseQuery,
  ExpenseResponse,
  GroupAnalyticsResponse,
  GroupBalancesResponse,
  GroupDetailResponse,
  GroupResponse,
  LoginRequest,
  MessageResponse,
  PageResponse,
  RegisterRequest,
  SettlementResponse,
  UpdateExpenseRequest,
  UpdateGroupRequest,
  UpdateProfileRequest,
  UserResponse,
  AlgorithmPreference,
} from './types';

export const authApi = {
  register: (body: RegisterRequest) =>
    apiRequest<AuthResponse>('/api/auth/register', { method: 'POST', body, anonymous: true }),
  login: (body: LoginRequest) =>
    apiRequest<AuthResponse>('/api/auth/login', { method: 'POST', body, anonymous: true }),
  logout: () => apiRequest<MessageResponse>('/api/auth/logout', { method: 'POST' }),
};

export const usersApi = {
  me: () => apiRequest<UserResponse>('/api/users/me'),
  updateMe: (body: UpdateProfileRequest) => apiRequest<UserResponse>('/api/users/me', { method: 'PUT', body }),
};

export const groupsApi = {
  list: () => apiRequest<GroupResponse[]>('/api/groups'),
  get: (groupId: number) => apiRequest<GroupDetailResponse>(`/api/groups/${groupId}`),
  create: (body: CreateGroupRequest) =>
    apiRequest<GroupDetailResponse>('/api/groups', {
      method: 'POST',
      body,
      idempotencyKey: newIdempotencyKey(),
    }),
  update: (groupId: number, body: UpdateGroupRequest) =>
    apiRequest<GroupDetailResponse>(`/api/groups/${groupId}`, { method: 'PUT', body }),
  addMember: (groupId: number, email: string) =>
    apiRequest<GroupDetailResponse>(`/api/groups/${groupId}/members`, {
      method: 'POST',
      body: { email },
      idempotencyKey: newIdempotencyKey(),
    }),
  removeMember: (groupId: number, userId: number) =>
    apiRequest<void>(`/api/groups/${groupId}/members/${userId}`, { method: 'DELETE' }),
  auditLogs: (groupId: number, page = 0, size = 20) =>
    apiRequest<PageResponse<AuditLogResponse>>(`/api/groups/${groupId}/audit-logs?page=${page}&size=${size}`),
};

function expenseQueryString(query: ExpenseQuery): string {
  const params = new URLSearchParams();
  if (query.page !== undefined) params.set('page', String(query.page));
  if (query.size !== undefined) params.set('size', String(query.size));
  if (query.sort) params.set('sort', query.sort);
  if (query.direction) params.set('direction', query.direction);
  if (query.status) params.set('status', query.status);
  if (query.category) params.set('category', query.category);
  if (query.from) params.set('from', query.from);
  if (query.to) params.set('to', query.to);
  if (query.q) params.set('q', query.q);
  const text = params.toString();
  return text ? `?${text}` : '';
}

export const expensesApi = {
  list: (groupId: number, query: ExpenseQuery = {}) =>
    apiRequest<PageResponse<ExpenseResponse>>(`/api/groups/${groupId}/expenses${expenseQueryString(query)}`),
  get: (expenseId: number) => apiRequest<ExpenseResponse>(`/api/expenses/${expenseId}`),
  create: (groupId: number, body: CreateExpenseRequest) =>
    apiRequest<ExpenseResponse>(`/api/groups/${groupId}/expenses`, {
      method: 'POST',
      body,
      idempotencyKey: newIdempotencyKey(),
    }),
  update: (expenseId: number, body: UpdateExpenseRequest) =>
    apiRequest<ExpenseResponse>(`/api/expenses/${expenseId}`, {
      method: 'PUT',
      body,
      idempotencyKey: newIdempotencyKey(),
    }),
  reverse: (expenseId: number, reason: string) =>
    apiRequest<ExpenseResponse>(`/api/expenses/${expenseId}/reverse`, {
      method: 'POST',
      body: { reason },
      idempotencyKey: newIdempotencyKey(),
    }),
};

export const balancesApi = {
  get: (groupId: number) => apiRequest<GroupBalancesResponse>(`/api/groups/${groupId}/balances`),
};

export const settlementsApi = {
  list: (groupId: number) => apiRequest<SettlementResponse[]>(`/api/groups/${groupId}/settlements`),
  preview: (groupId: number, algorithm: AlgorithmPreference) =>
    apiRequest<SettlementResponse>(`/api/groups/${groupId}/settlements/preview`, {
      method: 'POST',
      body: { algorithm },
      idempotencyKey: newIdempotencyKey(),
    }),
  confirm: (settlementId: number, body: ConfirmSettlementRequest) =>
    apiRequest<SettlementResponse>(`/api/settlements/${settlementId}/confirm`, {
      method: 'POST',
      body,
      idempotencyKey: newIdempotencyKey(),
    }),
};

export const analyticsApi = {
  group: (groupId: number) => apiRequest<GroupAnalyticsResponse>(`/api/groups/${groupId}/analytics`),
  dashboard: () => apiRequest<DashboardResponse>('/api/dashboard'),
};
