import { useCallback, useEffect, useState } from 'react';
import {
  ArrowRight,
  BadgeCheck,
  Ban,
  CircleDollarSign,
  HandCoins,
  Info,
  ShieldAlert,
  Sparkles,
} from 'lucide-react';
import { settlementsApi } from '../api/endpoints';
import type {
  AlgorithmPreference,
  PaymentMethod,
  SettlementResponse,
  SettlementStatus,
} from '../api/types';
import { useGroupContext } from '../components/GroupLayout';
import { useToast } from '../context/ToastContext';
import {
  PAYMENT_METHOD_LABELS,
  errorMessage,
  formatDateTime,
  formatMoney,
  settlementStatusLabel,
} from '../lib/format';
import {
  Badge,
  Button,
  Card,
  CardHeader,
  EmptyState,
  ErrorBanner,
  Field,
  Input,
  Modal,
  PageLoader,
  Select,
  cx,
} from '../components/ui';

const ALGORITHM_OPTIONS: { value: AlgorithmPreference; label: string }[] = [
  { value: 'AUTO', label: 'Auto (recommended)' },
  { value: 'EXACT', label: 'Exact minimum transfers' },
  { value: 'GREEDY', label: 'Greedy (fast)' },
];

const ALGORITHM_HELP: Record<AlgorithmPreference, string> = {
  AUTO: 'Uses exact minimum-transfer optimisation when the group has up to 16 non-zero balances, otherwise greedy matching.',
  EXACT: 'Subset dynamic programming with O(n·2^n) time. Guaranteed minimum number of transfers for up to 16 non-zero balances; larger groups fall back to greedy.',
  GREEDY: 'Priority-queue matching of the largest debtor with the largest creditor in O(n log n). Fast and valid, but not always the minimum number of transfers.',
};

const PAYMENT_METHODS = Object.keys(PAYMENT_METHOD_LABELS) as PaymentMethod[];

function statusTone(status: SettlementStatus): 'warning' | 'success' | 'neutral' {
  if (status === 'PENDING') return 'warning';
  if (status === 'CONFIRMED') return 'success';
  return 'neutral';
}

export default function SettlementsPage() {
  const { group } = useGroupContext();
  const toast = useToast();

  const [settlements, setSettlements] = useState<SettlementResponse[] | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [algorithm, setAlgorithm] = useState<AlgorithmPreference>('AUTO');
  const [generating, setGenerating] = useState(false);
  const [generateError, setGenerateError] = useState<string | null>(null);

  const [confirmTarget, setConfirmTarget] = useState<SettlementResponse | null>(null);
  const [method, setMethod] = useState<PaymentMethod>('UPI');
  const [reference, setReference] = useState('');
  const [confirmError, setConfirmError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setSettlements(await settlementsApi.list(group.id));
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [group.id]);

  useEffect(() => {
    void load();
  }, [load, group.updatedAt]);

  const onGenerate = async () => {
    setGenerateError(null);
    setGenerating(true);
    try {
      const plan = await settlementsApi.preview(group.id, algorithm);
      toast.success(
        `Plan created: ${plan.transferCount} ${plan.transferCount === 1 ? 'transfer' : 'transfers'} using the ${plan.algorithm === 'EXACT' ? 'exact' : 'greedy'} algorithm.`,
      );
      await load();
    } catch (err) {
      setGenerateError(errorMessage(err));
    } finally {
      setGenerating(false);
    }
  };

  const openConfirm = (settlement: SettlementResponse) => {
    setMethod('UPI');
    setReference('');
    setConfirmError(null);
    setConfirmTarget(settlement);
  };

  const onConfirm = async () => {
    if (!confirmTarget) return;
    setConfirmError(null);
    setConfirming(true);
    try {
      const confirmed = await settlementsApi.confirm(confirmTarget.id, {
        paymentMethod: method,
        reference: reference.trim() || undefined,
      });
      toast.success(`Settlement confirmed. ${confirmed.paymentRecords.length} payment ${confirmed.paymentRecords.length === 1 ? 'record' : 'records'} saved.`);
      setConfirmTarget(null);
      await load();
    } catch (err) {
      setConfirmError(errorMessage(err));
    } finally {
      setConfirming(false);
    }
  };

  const currency = group.currency;

  return (
    <div className="space-y-5">
      <Card>
        <CardHeader
          title="Generate a settlement plan"
          subtitle="SettleX reads the current balances and suggests who should pay whom"
          icon={<Sparkles className="h-4 w-4" aria-hidden="true" />}
        />
        <div className="p-5">
          <div className="grid gap-3 sm:grid-cols-[1fr_auto] sm:items-end">
            <Field label="Algorithm" htmlFor="settlement-algorithm" hint={ALGORITHM_HELP[algorithm]}>
              <Select
                id="settlement-algorithm"
                value={algorithm}
                onChange={(event) => setAlgorithm(event.target.value as AlgorithmPreference)}
              >
                {ALGORITHM_OPTIONS.map((option) => (
                  <option key={option.value} value={option.value}>
                    {option.label}
                  </option>
                ))}
              </Select>
            </Field>
            <Button onClick={() => void onGenerate()} loading={generating} className="sm:mb-[1.375rem]">
              <HandCoins className="h-4 w-4" aria-hidden="true" />
              Generate plan
            </Button>
          </div>
          {generateError && (
            <div className="mt-4">
              <ErrorBanner message={generateError} />
            </div>
          )}
          <div className="mt-4 flex flex-wrap items-start gap-2 rounded-xl border border-slate-200 bg-slate-50 px-3.5 py-3 text-xs leading-relaxed text-slate-600 dark:border-slate-800 dark:bg-slate-800/40 dark:text-slate-300">
            <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-amber-500" aria-hidden="true" />
            <span>
              <span className="font-semibold">SettleX never moves money.</span> A generated plan is only a suggestion. When a
              member confirms it, SettleX stores member-confirmed payment records. External payment processing is not
              implemented, so records are never marked as externally verified. Creating a new plan or changing an expense
              cancels older pending plans.
            </span>
          </div>
        </div>
      </Card>

      {error && <ErrorBanner message={error} onRetry={() => void load()} />}
      {loading && !settlements && <PageLoader label="Loading settlement history…" />}

      {settlements && settlements.length === 0 && !loading && (
        <Card className="p-6">
          <EmptyState
            icon={<CircleDollarSign className="h-5 w-5" aria-hidden="true" />}
            title="No settlement plans yet"
            description="Add expenses first, then generate a plan to see the smallest set of transfers that clears every balance."
          />
        </Card>
      )}

      {settlements && settlements.length > 0 && (
        <div className="space-y-4">
          {settlements.map((settlement) => {
            const cancelled = settlement.status === 'CANCELLED';
            return (
              <Card
                key={settlement.id}
                className={cx(
                  cancelled && 'opacity-70',
                  settlement.status === 'PENDING' && 'border-amber-300/70 dark:border-amber-500/40',
                )}
              >
                <div className="flex flex-wrap items-start justify-between gap-3 border-b border-slate-100 px-5 py-4 dark:border-slate-800">
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">Plan #{settlement.id}</h3>
                      <Badge tone={statusTone(settlement.status)}>{settlementStatusLabel(settlement.status)}</Badge>
                      <Badge tone={settlement.algorithm === 'EXACT' ? 'brand' : 'info'}>
                        {settlement.algorithm === 'EXACT' ? 'Exact minimum' : 'Greedy'}
                      </Badge>
                    </div>
                    <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                      Created by {settlement.createdByName} · {formatDateTime(settlement.createdAt)}
                      {settlement.confirmedAt && ` · confirmed ${formatDateTime(settlement.confirmedAt)}`}
                    </p>
                  </div>
                  <div className="text-right">
                    <p className="text-[11px] font-medium uppercase tracking-wide text-slate-400">Total to transfer</p>
                    <p className="text-lg font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                      {formatMoney(settlement.totalAmountMinor, settlement.currency)}
                    </p>
                    <p className="text-xs text-slate-500 dark:text-slate-400">
                      {settlement.transferCount} {settlement.transferCount === 1 ? 'transfer' : 'transfers'}
                    </p>
                  </div>
                </div>

                <div className="px-5 py-4">
                  {cancelled && (
                    <p className="mb-3 flex items-start gap-2 rounded-lg bg-slate-100 px-3 py-2 text-xs text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                      <Ban className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                      Cancelled automatically when a newer plan was generated or an expense changed. It can no longer be confirmed.
                    </p>
                  )}
                  <ul className="space-y-2">
                    {settlement.transfers.map((transfer) => (
                      <li
                        key={transfer.id}
                        className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-200 px-3.5 py-2.5 text-sm dark:border-slate-800"
                      >
                        <span className="flex min-w-0 flex-wrap items-center gap-2">
                          <span className="font-medium text-slate-900 dark:text-slate-100">{transfer.fromUserName}</span>
                          <ArrowRight className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                          <span className="font-medium text-slate-900 dark:text-slate-100">{transfer.toUserName}</span>
                        </span>
                        <span className="flex items-center gap-3">
                          <span className="font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                            {formatMoney(transfer.amountMinor, settlement.currency)}
                          </span>
                          {transfer.status === 'CONFIRMED' && (
                            <Badge tone="success">
                              <BadgeCheck className="h-3 w-3" aria-hidden="true" />
                              Paid
                            </Badge>
                          )}
                        </span>
                      </li>
                    ))}
                  </ul>

                  {settlement.status === 'PENDING' && (
                    <div className="mt-4 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-3 text-xs text-amber-900 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-200">
                      <span className="flex items-start gap-2">
                        <Info className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                        This is a suggestion only. The balances change only when expenses change.
                      </span>
                      <Button size="sm" onClick={() => openConfirm(settlement)}>
                        <BadgeCheck className="h-4 w-4" aria-hidden="true" />
                        Confirm as paid
                      </Button>
                    </div>
                  )}

                  {settlement.status === 'CONFIRMED' && (
                    <div className="mt-4">
                      <h4 className="text-xs font-semibold uppercase tracking-wide text-slate-500 dark:text-slate-400">
                        Payment records (member-confirmed)
                      </h4>
                      <ul className="mt-2 divide-y divide-slate-100 rounded-xl border border-slate-200 dark:divide-slate-800 dark:border-slate-800">
                        {settlement.paymentRecords.map((payment) => (
                          <li key={payment.id} className="flex flex-wrap items-center justify-between gap-2 px-3.5 py-2.5 text-xs">
                            <span className="text-slate-700 dark:text-slate-300">
                              <span className="font-semibold">
                                {payment.payerName} → {payment.payeeName}
                              </span>{' '}
                              · {formatMoney(payment.amountMinor, payment.currency)} ·{' '}
                              {PAYMENT_METHOD_LABELS[payment.paymentMethod] ?? payment.paymentMethod}
                              {payment.reference && ` · ref ${payment.reference}`}
                            </span>
                            <Badge tone={payment.externallyVerified ? 'success' : 'info'}>
                              {payment.externallyVerified ? 'Externally verified' : 'Member-confirmed · not externally verified'}
                            </Badge>
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}
                </div>
              </Card>
            );
          })}
        </div>
      )}

      <Modal
        open={confirmTarget !== null}
        title="Confirm settlement as paid"
        onClose={() => setConfirmTarget(null)}
        footer={
          <>
            <Button variant="secondary" onClick={() => setConfirmTarget(null)}>
              Cancel
            </Button>
            <Button onClick={() => void onConfirm()} loading={confirming}>
              Confirm payments
            </Button>
          </>
        }
      >
        {confirmError && (
          <div className="mb-3">
            <ErrorBanner message={confirmError} />
          </div>
        )}
        {confirmTarget && (
          <>
            <p className="text-sm text-slate-600 dark:text-slate-300">
              Confirm that the {confirmTarget.transferCount}{' '}
              {confirmTarget.transferCount === 1 ? 'transfer' : 'transfers'} of{' '}
              <span className="font-semibold">{formatMoney(confirmTarget.totalAmountMinor, currency)}</span> were paid
              outside SettleX. The balances stay the same; SettleX records one payment record per transfer.
            </p>
            <ul className="mt-3 space-y-1.5 rounded-xl bg-slate-50 p-3 text-xs text-slate-600 dark:bg-slate-800/50 dark:text-slate-300">
              {confirmTarget.transfers.map((transfer) => (
                <li key={transfer.id} className="flex items-center justify-between gap-2">
                  <span>
                    {transfer.fromUserName} → {transfer.toUserName}
                  </span>
                  <span className="font-semibold tabular-nums">{formatMoney(transfer.amountMinor, currency)}</span>
                </li>
              ))}
            </ul>
            <div className="mt-4 space-y-3">
              <Field label="Payment method" htmlFor="confirm-method">
                <Select id="confirm-method" value={method} onChange={(event) => setMethod(event.target.value as PaymentMethod)}>
                  {PAYMENT_METHODS.map((option) => (
                    <option key={option} value={option}>
                      {PAYMENT_METHOD_LABELS[option]}
                    </option>
                  ))}
                </Select>
              </Field>
              <Field label="Reference (optional)" htmlFor="confirm-reference" hint="For example a UPI transaction id or receipt number (max 100 characters).">
                <Input
                  id="confirm-reference"
                  value={reference}
                  onChange={(event) => setReference(event.target.value)}
                  maxLength={100}
                  placeholder="TXN-123456"
                />
              </Field>
            </div>
            <p className="mt-4 flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-200">
              <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
              SettleX does not contact a payment provider. These records are marked “member-confirmed” and are not
              externally verified.
            </p>
          </>
        )}
      </Modal>
    </div>
  );
}
