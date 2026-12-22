import { afterEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ToastProvider } from '../context/ToastContext';
import type { SettlementResponse } from '../api/types';
import SettlementsPage from './SettlementsPage';

const { groupMock } = vi.hoisted(() => {
  const now = '2026-12-20T10:00:00';
  return {
    groupMock: {
      id: 7,
      name: 'Goa Trip',
      description: null,
      currency: 'INR',
      createdBy: 1,
      createdByName: 'Asha Rao',
      myRole: 'ADMIN' as const,
      memberCount: 2,
      pendingSettlementId: 1,
      createdAt: now,
      updatedAt: now,
      members: [
        { userId: 1, name: 'Asha Rao', email: 'asha@example.com', memberRole: 'ADMIN' as const, joinedAt: now },
        { userId: 2, name: 'Ravi', email: 'ravi@example.com', memberRole: 'MEMBER' as const, joinedAt: now },
      ],
      balances: {
        groupId: 7,
        currency: 'INR',
        totalExpenseMinor: 100000,
        expenseCount: 1,
        totalOutstandingMinor: 30000,
        balances: [],
      },
    },
  };
});

vi.mock('../components/GroupLayout', () => ({
  useGroupContext: () => ({
    group: groupMock,
    applyGroup: () => undefined,
    reload: async () => undefined,
  }),
}));

function fakeResponse(status: number, body?: unknown) {
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => (body === undefined ? '' : JSON.stringify(body)),
  };
}

const PENDING: SettlementResponse = {
  id: 1,
  groupId: 7,
  status: 'PENDING',
  algorithm: 'EXACT',
  currency: 'INR',
  totalAmountMinor: 30000,
  transferCount: 1,
  createdBy: 1,
  createdByName: 'Asha Rao',
  createdAt: '2026-12-20T11:00:00',
  confirmedBy: null,
  confirmedAt: null,
  transfers: [
    {
      id: 100,
      fromUserId: 2,
      fromUserName: 'Ravi',
      toUserId: 1,
      toUserName: 'Asha Rao',
      amountMinor: 30000,
      status: 'PENDING',
    },
  ],
  paymentRecords: [],
};

const CONFIRMED: SettlementResponse = {
  ...PENDING,
  status: 'CONFIRMED',
  confirmedBy: 1,
  confirmedAt: '2026-12-21T09:00:00',
  transfers: [{ ...PENDING.transfers[0], status: 'CONFIRMED' }],
  paymentRecords: [
    {
      id: 500,
      transferId: 100,
      payerId: 2,
      payerName: 'Ravi',
      payeeId: 1,
      payeeName: 'Asha Rao',
      amountMinor: 30000,
      currency: 'INR',
      paymentMethod: 'UPI',
      reference: 'TXN-1',
      externallyVerified: false,
      recordedBy: 1,
      recordedAt: '2026-12-21T09:00:00',
    },
  ],
};

function renderPage() {
  return render(
    <ToastProvider>
      <SettlementsPage />
    </ToastProvider>,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('SettlementsPage', () => {
  it('shows an empty state when the group has no plans', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => fakeResponse(200, [])),
    );
    renderPage();
    expect(await screen.findByText('No settlement plans yet')).toBeInTheDocument();
  });

  it('shows a pending suggestion as a plan, then confirms it with one payment record per transfer', async () => {
    let current: SettlementResponse = PENDING;
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/groups/7/settlements') && method === 'GET') {
        return fakeResponse(200, [current]);
      }
      if (url.endsWith('/api/settlements/1/confirm') && method === 'POST') {
        current = CONFIRMED;
        return fakeResponse(200, CONFIRMED);
      }
      return fakeResponse(404, { code: 'NOT_FOUND', message: 'Not found' });
    });
    vi.stubGlobal('fetch', fetchMock);
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByText('Plan #1')).toBeInTheDocument();
    expect(screen.getByText('Pending')).toBeInTheDocument();
    expect(screen.getByText('Exact minimum')).toBeInTheDocument();
    expect(screen.getByText('Ravi')).toBeInTheDocument();
    expect(screen.getByText('Asha Rao')).toBeInTheDocument();
    expect(screen.getByText(/This is a suggestion only/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Confirm as paid/ }));
    expect(await screen.findByText('Confirm settlement as paid')).toBeInTheDocument();
    expect(screen.getByText(/not\s+externally verified/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Confirm payments' }));

    await waitFor(() => {
      const call = fetchMock.mock.calls.find(([input]) => String(input).endsWith('/api/settlements/1/confirm'));
      expect(call).toBeDefined();
    });
    const confirmCall = fetchMock.mock.calls.find(([input]) => String(input).endsWith('/api/settlements/1/confirm'))!;
    const [, init] = confirmCall as [string, RequestInit];
    expect(init.method).toBe('POST');
    expect(JSON.parse(String(init.body))).toEqual({ paymentMethod: 'UPI' });
    expect((init.headers as Record<string, string>)['Idempotency-Key']).toBeTruthy();

    expect(await screen.findByText(/Settlement confirmed\. 1 payment record saved\./)).toBeInTheDocument();
    expect(await screen.findByText('Payment records (member-confirmed)')).toBeInTheDocument();
    expect(screen.getByText(/Member-confirmed · not externally verified/)).toBeInTheDocument();
    expect(screen.getByText(/ref TXN-1/)).toBeInTheDocument();
  });

  it('generates a plan with the selected algorithm and sends an idempotency key', async () => {
    const plans: SettlementResponse[] = [];
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/groups/7/settlements') && method === 'GET') {
        return fakeResponse(200, plans);
      }
      if (url.endsWith('/api/groups/7/settlements/preview') && method === 'POST') {
        plans.unshift(PENDING);
        return fakeResponse(201, PENDING);
      }
      return fakeResponse(404, { code: 'NOT_FOUND', message: 'Not found' });
    });
    vi.stubGlobal('fetch', fetchMock);
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByText('No settlement plans yet')).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Algorithm'), 'EXACT');
    await user.click(screen.getByRole('button', { name: /Generate plan/ }));

    expect(await screen.findByText(/Plan created: 1 transfer using the exact algorithm\./)).toBeInTheDocument();
    const previewCall = fetchMock.mock.calls.find(([input]) => String(input).endsWith('/api/groups/7/settlements/preview'))!;
    const [, init] = previewCall as [string, RequestInit];
    expect(JSON.parse(String(init.body))).toEqual({ algorithm: 'EXACT' });
    expect((init.headers as Record<string, string>)['Idempotency-Key']).toBeTruthy();
    expect(await screen.findByText('Plan #1')).toBeInTheDocument();
  });
});
