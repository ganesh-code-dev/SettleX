import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ArrowLeft, Calculator, Check, Info, Save, Split, Users } from 'lucide-react';
import { expensesApi } from '../api/endpoints';
import type { ExpenseResponse, SplitType, UpdateExpenseRequest } from '../api/types';
import { useGroupContext } from '../components/GroupLayout';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import {
  SPLIT_TYPE_HINTS,
  SPLIT_TYPE_LABELS,
  CATEGORY_OPTIONS,
  errorMessage,
  formatMoney,
  formatPercentBps,
  minorToInput,
  parseDecimalToMinor,
  todayIso,
} from '../lib/format';
import {
  distributeEqually,
  emptyExpenseForm,
  expenseToFormValues,
  validateExpenseForm,
  type ExpenseFormValues,
  type PayerDraft,
} from '../lib/expenseForm';
import {
  Badge,
  Button,
  Card,
  CardHeader,
  ErrorBanner,
  Field,
  Input,
  PageLoader,
  Select,
  Textarea,
  cx,
} from '../components/ui';

const SPLIT_TYPES: SplitType[] = ['EQUAL', 'EXACT', 'PERCENTAGE', 'SHARES'];

export default function ExpenseFormPage() {
  const { group, reload } = useGroupContext();
  const { expenseId: expenseIdParam } = useParams();
  const expenseId = expenseIdParam ? Number(expenseIdParam) : null;
  const isEdit = expenseId !== null;
  const navigate = useNavigate();
  const toast = useToast();
  const { user } = useAuth();

  const memberIds = useMemo(
    () => group.members.map((member) => member.userId).sort((a, b) => a - b),
    [group.members],
  );
  const memberName = useCallback(
    (userId: number) => group.members.find((member) => member.userId === userId)?.name ?? `User ${userId}`,
    [group.members],
  );

  const [values, setValues] = useState<ExpenseFormValues>(() => emptyExpenseForm(memberIds));
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [loadingExpense, setLoadingExpense] = useState(isEdit);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [loadedExpense, setLoadedExpense] = useState<ExpenseResponse | null>(null);

  // Load the expense when editing.
  useEffect(() => {
    if (expenseId === null) {
      setLoadedExpense(null);
      setValues(emptyExpenseForm(memberIds));
      setErrors({});
      return;
    }
    let cancelled = false;
    setLoadingExpense(true);
    setLoadError(null);
    expensesApi
      .get(expenseId)
      .then((expense) => {
        if (cancelled) return;
        setLoadedExpense(expense);
        setValues(expenseToFormValues(expense, memberIds));
        setErrors({});
      })
      .catch((err) => {
        if (!cancelled) setLoadError(errorMessage(err));
      })
      .finally(() => {
        if (!cancelled) setLoadingExpense(false);
      });
    return () => {
      cancelled = true;
    };
  }, [expenseId, memberIds]);

  const selectedPayers = values.payers.filter((payer) => payer.selected);
  const selectedParticipants = values.participants.filter((participant) => participant.selected);
  const amountMinor = parseDecimalToMinor(values.amount);
  const payerAssigned = selectedPayers.reduce((sum, payer) => {
    const minor = parseDecimalToMinor(payer.amount);
    return sum + (minor ?? 0);
  }, 0);

  const setField = <K extends keyof ExpenseFormValues>(key: K, value: ExpenseFormValues[K]) => {
    setValues((prev) => ({ ...prev, [key]: value }));
    setErrors((prev) => {
      if (!prev[key as string]) return prev;
      const next = { ...prev };
      delete next[key as string];
      return next;
    });
  };

  const setAmount = (amount: string) => {
    setValues((prev) => {
      const next = { ...prev, amount };
      const selected = prev.payers.filter((payer) => payer.selected);
      // With a single payer, the payer always pays the full amount.
      if (selected.length === 1) {
        const onlyId = selected[0].userId;
        next.payers = prev.payers.map((payer) => (payer.userId === onlyId ? { ...payer, amount } : payer));
      }
      return next;
    });
    setErrors((prev) => {
      const next = { ...prev };
      delete next.amount;
      delete next.payers;
      return next;
    });
  };

  const togglePayer = (userId: number) => {
    setValues((prev) => {
      const currentlySelected = prev.payers.filter((payer) => payer.selected);
      const target = prev.payers.find((payer) => payer.userId === userId);
      if (!target) return prev;
      if (target.selected) {
        return {
          ...prev,
          payers: prev.payers.map((payer) => (payer.userId === userId ? { ...payer, selected: false } : payer)),
        };
      }
      const isFirst = currentlySelected.length === 0;
      return {
        ...prev,
        payers: prev.payers.map((payer) =>
          payer.userId === userId ? { ...payer, selected: true, amount: isFirst ? prev.amount : payer.amount } : payer,
        ),
      };
    });
  };

  const updatePayerAmount = (userId: number, amount: string) => {
    setValues((prev) => ({
      ...prev,
      payers: prev.payers.map((payer) => (payer.userId === userId ? { ...payer, amount } : payer)),
    }));
  };

  const splitPayersEqually = () => {
    if (amountMinor === null || amountMinor <= 0 || selectedPayers.length === 0) {
      setErrors((prev) => ({ ...prev, payers: 'Enter a valid amount and select payers first.' }));
      return;
    }
    const shares = distributeEqually(amountMinor, selectedPayers.length);
    let index = 0;
    setValues((prev) => ({
      ...prev,
      payers: prev.payers.map((payer) => {
        if (!payer.selected) return payer;
        const value = shares[index++];
        return { ...payer, amount: minorToInput(value) };
      }),
    }));
    setErrors((prev) => {
      const next = { ...prev };
      delete next.payers;
      return next;
    });
  };

  const toggleParticipant = (userId: number) => {
    setValues((prev) => ({
      ...prev,
      participants: prev.participants.map((participant) =>
        participant.userId === userId ? { ...participant, selected: !participant.selected } : participant,
      ),
    }));
  };

  const updateParticipantValue = (userId: number, value: string) => {
    setValues((prev) => ({
      ...prev,
      participants: prev.participants.map((participant) =>
        participant.userId === userId ? { ...participant, value } : participant,
      ),
    }));
  };

  const fillParticipantsEqually = () => {
    const selectedIds = selectedParticipants.map((participant) => participant.userId);
    if (selectedIds.length === 0) return;
    setValues((prev) => {
      if (prev.splitType === 'EXACT') {
        const total = parseDecimalToMinor(prev.amount);
        if (total === null || total <= 0) {
          setErrors((current) => ({ ...current, amount: 'Enter the expense amount first.' }));
          return prev;
        }
        const shares = distributeEqually(total, selectedIds.length);
        let index = 0;
        return {
          ...prev,
          participants: prev.participants.map((participant) =>
            participant.selected ? { ...participant, value: minorToInput(shares[index++]) } : participant,
          ),
        };
      }
      if (prev.splitType === 'PERCENTAGE') {
        const bps = distributeEqually(10_000, selectedIds.length);
        let index = 0;
        return {
          ...prev,
          participants: prev.participants.map((participant) =>
            participant.selected ? { ...participant, value: minorToInput(bps[index++]) } : participant,
          ),
        };
      }
      // SHARES: one unit each
      return {
        ...prev,
        participants: prev.participants.map((participant) =>
          participant.selected ? { ...participant, value: '1' } : participant,
        ),
      };
    });
    setErrors((prev) => {
      const next = { ...prev };
      delete next.participants;
      return next;
    });
  };

  const onSubmit = async (event: FormEvent) => {
    event.preventDefault();
    setSubmitError(null);
    const result = validateExpenseForm(values, {
      currency: group.currency,
      requireCorrectionReason: isEdit,
      today: todayIso(),
    });
    setErrors(result.errors);
    if (!result.valid || !result.payload) {
      return;
    }
    setSubmitting(true);
    try {
      if (isEdit && expenseId !== null) {
        const updated = await expensesApi.update(expenseId, result.payload as UpdateExpenseRequest);
        toast.success(`"${updated.description}" corrected (revision ${updated.revision}).`);
      } else {
        const created = await expensesApi.create(group.id, result.payload);
        toast.success(`"${created.description}" added to ${group.name}.`);
      }
      await reload();
      navigate(`/groups/${group.id}/expenses`);
    } catch (err) {
      setSubmitError(errorMessage(err));
    } finally {
      setSubmitting(false);
    }
  };

  if (isEdit && loadingExpense) {
    return <PageLoader label="Loading expense…" />;
  }
  if (isEdit && loadError) {
    return <ErrorBanner message={loadError} />;
  }
  if (isEdit && loadedExpense) {
    const canEdit =
      loadedExpense.status === 'ACTIVE' &&
      (loadedExpense.createdBy === user?.id || group.myRole === 'ADMIN');
    if (!canEdit) {
      return (
        <Card className="p-6">
          <ErrorBanner
            message={
              loadedExpense.status !== 'ACTIVE'
                ? 'Reversed expenses cannot be corrected. Add a new expense instead.'
                : 'Only the expense creator or a group admin can correct this expense.'
            }
          />
          <div className="mt-4">
            <Link to={`/groups/${group.id}/expenses`}>
              <Button variant="secondary">Back to expenses</Button>
            </Link>
          </div>
        </Card>
      );
    }
  }

  return (
    <form onSubmit={onSubmit} noValidate className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <Link
            to={`/groups/${group.id}/expenses`}
            className="inline-flex items-center gap-1.5 text-sm font-medium text-slate-500 transition hover:text-brand-600 dark:text-slate-400 dark:hover:text-brand-300"
          >
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            Back to expenses
          </Link>
          <h2 className="mt-2 text-xl font-semibold tracking-tight text-slate-900 dark:text-slate-50">
            {isEdit ? `Correct expense #${expenseId}` : 'Add an expense'}
          </h2>
          <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
            Amounts are entered in {group.currency} and sent to the server as whole paise.{' '}
            {isEdit && loadedExpense && <Badge tone="info">Current revision {loadedExpense.revision}</Badge>}
          </p>
        </div>
      </div>

      {submitError && <ErrorBanner message={submitError} />}
      {Object.keys(errors).length > 0 && (
        <div
          role="alert"
          className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800 dark:border-rose-900/60 dark:bg-rose-950/50 dark:text-rose-200"
        >
          Please fix the highlighted problems before saving.
        </div>
      )}

      <Card>
        <CardHeader title="Expense details" subtitle={`Group currency: ${group.currency}`} icon={<Split className="h-4 w-4" aria-hidden="true" />} />
        <div className="grid gap-4 p-5 sm:grid-cols-2">
          <Field label="Description" htmlFor="expense-description" error={errors.description} className="sm:col-span-2">
            <Input
              id="expense-description"
              value={values.description}
              onChange={(event) => setField('description', event.target.value)}
              placeholder="For example: Dinner at the beach shack"
              maxLength={255}
              invalid={Boolean(errors.description)}
            />
          </Field>

          <Field
            label={`Amount (${group.currency})`}
            htmlFor="expense-amount"
            error={errors.amount}
            hint={amountMinor !== null && amountMinor > 0 ? `${amountMinor} paise` : 'Up to 2 decimals, for example 1250.50'}
          >
            <Input
              id="expense-amount"
              inputMode="decimal"
              value={values.amount}
              onChange={(event) => setAmount(event.target.value)}
              placeholder="0.00"
              invalid={Boolean(errors.amount)}
            />
          </Field>

          <Field label="Category" htmlFor="expense-category">
            <Select
              id="expense-category"
              value={values.category}
              onChange={(event) => setField('category', event.target.value as ExpenseFormValues['category'])}
            >
              {CATEGORY_OPTIONS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </Select>
          </Field>

          <Field label="Expense date" htmlFor="expense-date" error={errors.expenseDate}>
            <Input
              id="expense-date"
              type="date"
              max={todayIso()}
              value={values.expenseDate}
              onChange={(event) => setField('expenseDate', event.target.value)}
              invalid={Boolean(errors.expenseDate)}
            />
          </Field>

          <Field
            label="Split method"
            htmlFor="expense-split-type"
            hint={SPLIT_TYPE_HINTS[values.splitType]}
            className="sm:col-span-2"
          >
            <Select
              id="expense-split-type"
              value={values.splitType}
              onChange={(event) => setField('splitType', event.target.value as SplitType)}
            >
              {SPLIT_TYPES.map((type) => (
                <option key={type} value={type}>
                  {SPLIT_TYPE_LABELS[type]}
                </option>
              ))}
            </Select>
          </Field>
        </div>
      </Card>

      <Card>
        <CardHeader
          title="Who paid?"
          subtitle="Select one or more members who paid. The selected amounts must add up to the expense amount."
          icon={<Users className="h-4 w-4" aria-hidden="true" />}
          action={
            <Button variant="secondary" size="sm" onClick={splitPayersEqually} disabled={selectedPayers.length < 2}>
              <Calculator className="h-3.5 w-3.5" aria-hidden="true" />
              Split equally
            </Button>
          }
        />
        <div className="p-5">
          {errors.payers && (
            <p className="mb-3 rounded-lg bg-rose-50 px-3 py-2 text-xs font-medium text-rose-700 dark:bg-rose-950/50 dark:text-rose-300" role="alert">
              {errors.payers}
            </p>
          )}
          <ul className="grid gap-3 sm:grid-cols-2">
            {values.payers.map((payer: PayerDraft) => (
              <li
                key={payer.userId}
                className={cx(
                  'rounded-xl border p-3 transition',
                  payer.selected
                    ? 'border-brand-300 bg-brand-50/40 dark:border-brand-500/50 dark:bg-brand-500/5'
                    : 'border-slate-200 dark:border-slate-800',
                )}
              >
                <label className="flex cursor-pointer items-center gap-3">
                  <input
                    type="checkbox"
                    className="h-4 w-4 rounded border-slate-300 text-brand-600 accent-brand-600"
                    checked={payer.selected}
                    onChange={() => togglePayer(payer.userId)}
                  />
                  <span className="flex-1 truncate text-sm font-medium text-slate-800 dark:text-slate-200">
                    {memberName(payer.userId)}
                    {payer.userId === user?.id && <span className="ml-1 text-xs text-slate-400">(you)</span>}
                  </span>
                </label>
                {payer.selected && (
                  <div className="mt-2.5">
                    <Input
                      aria-label={`Amount paid by ${memberName(payer.userId)}`}
                      inputMode="decimal"
                      placeholder="0.00"
                      value={payer.amount}
                      onChange={(event) => updatePayerAmount(payer.userId, event.target.value)}
                      invalid={Boolean(errors.payers)}
                    />
                  </div>
                )}
              </li>
            ))}
          </ul>
          {selectedPayers.length > 0 && amountMinor !== null && amountMinor > 0 && (
            <p
              className={cx(
                'mt-3 text-xs font-medium',
                payerAssigned === amountMinor ? 'text-emerald-600 dark:text-emerald-400' : 'text-amber-600 dark:text-amber-400',
              )}
            >
              Assigned {formatMoney(payerAssigned, group.currency)} of {formatMoney(amountMinor, group.currency)}
              {payerAssigned === amountMinor ? ' — balanced' : ` — ${formatMoney(Math.abs(amountMinor - payerAssigned), group.currency)} remaining`}
            </p>
          )}
        </div>
      </Card>

      <Card>
        <CardHeader
          title="How do we split it?"
          subtitle={SPLIT_TYPE_HINTS[values.splitType]}
          icon={<Check className="h-4 w-4" aria-hidden="true" />}
          action={
            values.splitType !== 'EQUAL' ? (
              <Button variant="secondary" size="sm" onClick={fillParticipantsEqually}>
                <Calculator className="h-3.5 w-3.5" aria-hidden="true" />
                {values.splitType === 'EXACT' ? 'Split equally' : values.splitType === 'PERCENTAGE' ? 'Equal %' : '1 unit each'}
              </Button>
            ) : undefined
          }
        />
        <div className="p-5">
          {errors.participants && (
            <p className="mb-3 rounded-lg bg-rose-50 px-3 py-2 text-xs font-medium text-rose-700 dark:bg-rose-950/50 dark:text-rose-300" role="alert">
              {errors.participants}
            </p>
          )}
          <ul className="grid gap-3 sm:grid-cols-2">
            {values.participants.map((participant) => (
              <li
                key={participant.userId}
                className={cx(
                  'rounded-xl border p-3 transition',
                  participant.selected
                    ? 'border-brand-300 bg-brand-50/40 dark:border-brand-500/50 dark:bg-brand-500/5'
                    : 'border-slate-200 dark:border-slate-800',
                )}
              >
                <label className="flex cursor-pointer items-center gap-3">
                  <input
                    type="checkbox"
                    className="h-4 w-4 rounded border-slate-300 text-brand-600 accent-brand-600"
                    checked={participant.selected}
                    onChange={() => toggleParticipant(participant.userId)}
                  />
                  <span className="flex-1 truncate text-sm font-medium text-slate-800 dark:text-slate-200">
                    {memberName(participant.userId)}
                    {participant.userId === user?.id && <span className="ml-1 text-xs text-slate-400">(you)</span>}
                  </span>
                </label>
                {participant.selected && values.splitType !== 'EQUAL' && (
                  <div className="mt-2.5">
                    <div className="relative">
                      <Input
                        aria-label={
                          values.splitType === 'EXACT'
                            ? `Share for ${memberName(participant.userId)} in ${group.currency}`
                            : values.splitType === 'PERCENTAGE'
                              ? `Percentage for ${memberName(participant.userId)}`
                              : `Units for ${memberName(participant.userId)}`
                        }
                        inputMode={values.splitType === 'SHARES' ? 'numeric' : 'decimal'}
                        placeholder={
                          values.splitType === 'EXACT' ? '0.00' : values.splitType === 'PERCENTAGE' ? '0' : '1'
                        }
                        value={participant.value}
                        onChange={(event) => updateParticipantValue(participant.userId, event.target.value)}
                        invalid={Boolean(errors.participants)}
                        className={values.splitType === 'SHARES' ? undefined : 'pr-10'}
                      />
                      {values.splitType !== 'SHARES' && (
                        <span className="pointer-events-none absolute right-3 top-1/2 -translate-y-1/2 text-xs font-medium text-slate-400">
                          {values.splitType === 'EXACT' ? group.currency : '%'}
                        </span>
                      )}
                    </div>
                  </div>
                )}
              </li>
            ))}
          </ul>
          <p className="mt-3 flex items-start gap-1.5 text-xs text-slate-500 dark:text-slate-400">
            <Info className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
            <span>
              {selectedParticipants.length} {selectedParticipants.length === 1 ? 'participant' : 'participants'} selected ·{' '}
              {SPLIT_TYPE_LABELS[values.splitType]}
              {values.splitType === 'PERCENTAGE' && selectedParticipants.length > 0 && (
                <>
                  {' '}
                  · entered{' '}
                  {formatPercentBps(
                    selectedParticipants.reduce((sum, participant) => sum + (parseDecimalToMinor(participant.value) ?? 0), 0),
                  )}
                </>
              )}
            </span>
          </p>
        </div>
      </Card>

      {isEdit && (
        <Card>
          <CardHeader
            title="Correction reason"
            subtitle="Required. The previous and new values are written to the audit log."
          />
          <div className="p-5">
            <Field label="Why are you correcting this expense?" htmlFor="expense-correction-reason" error={errors.correctionReason}>
              <Textarea
                id="expense-correction-reason"
                value={values.correctionReason}
                onChange={(event) => setField('correctionReason', event.target.value)}
                placeholder="For example: wrong split between Rahul and Kiran"
                maxLength={300}
                invalid={Boolean(errors.correctionReason)}
              />
            </Field>
            <p className="mt-2 text-xs text-slate-500 dark:text-slate-400">
              Correcting an expense invalidates any pending settlement suggestion and evicts cached balances.
            </p>
          </div>
        </Card>
      )}

      <div className="flex flex-wrap items-center justify-end gap-2">
        <Link to={`/groups/${group.id}/expenses`}>
          <Button variant="secondary">Cancel</Button>
        </Link>
        <Button type="submit" loading={submitting}>
          <Save className="h-4 w-4" aria-hidden="true" />
          {isEdit ? 'Save correction' : 'Add expense'}
        </Button>
      </div>
    </form>
  );
}
