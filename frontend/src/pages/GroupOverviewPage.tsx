import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import {
  ArrowRight,
  HandCoins,
  Pencil,
  Receipt,
  Scale,
  TrendingDown,
  TrendingUp,
  Users,
  Wallet,
} from 'lucide-react';
import { expensesApi, groupsApi } from '../api/endpoints';
import type { ExpenseResponse } from '../api/types';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { useGroupContext } from '../components/GroupLayout';
import {
  CATEGORY_COLORS,
  CATEGORY_LABELS,
  errorMessage,
  formatDate,
  formatMoney,
  formatSignedMoney,
  SPLIT_TYPE_LABELS,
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
  NetBalance,
  PageLoader,
  Textarea,
  cx,
} from '../components/ui';

export default function GroupOverviewPage() {
  const { group, applyGroup } = useGroupContext();
  const { user } = useAuth();
  const toast = useToast();
  const [recent, setRecent] = useState<ExpenseResponse[] | null>(null);
  const [recentError, setRecentError] = useState<string | null>(null);

  const [editOpen, setEditOpen] = useState(false);
  const [name, setName] = useState(group.name);
  const [description, setDescription] = useState(group.description ?? '');
  const [editError, setEditError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  const loadRecent = useCallback(async () => {
    setRecentError(null);
    try {
      const page = await expensesApi.list(group.id, { page: 0, size: 5, sort: 'expenseDate', direction: 'desc' });
      setRecent(page.content);
    } catch (err) {
      setRecentError(errorMessage(err));
    }
  }, [group.id]);

  useEffect(() => {
    void loadRecent();
  }, [loadRecent, group.updatedAt]);

  const balances = group.balances;
  const myBalance = balances.balances.find((entry) => entry.userId === user?.id);
  const myNet = myBalance?.netBalanceMinor ?? 0;
  const creditors = balances.balances.filter((entry) => entry.netBalanceMinor > 0);
  const debtors = balances.balances.filter((entry) => entry.netBalanceMinor < 0);
  const maxAbs = Math.max(1, ...balances.balances.map((entry) => Math.abs(entry.netBalanceMinor)));

  const openEdit = () => {
    setName(group.name);
    setDescription(group.description ?? '');
    setEditError(null);
    setEditOpen(true);
  };

  const onSaveEdit = async (event: FormEvent) => {
    event.preventDefault();
    setEditError(null);
    if (name.trim().length < 2) {
      setEditError('Group name must be at least 2 characters.');
      return;
    }
    setSaving(true);
    try {
      const updated = await groupsApi.update(group.id, {
        name: name.trim(),
        description: description.trim() || undefined,
      });
      applyGroup(updated);
      toast.success('Group updated.');
      setEditOpen(false);
    } catch (err) {
      setEditError(errorMessage(err));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <Card className="p-5">
          <div className="flex items-start justify-between">
            <div>
              <p className="text-xs font-medium uppercase tracking-wide text-slate-500 dark:text-slate-400">Total expenses</p>
              <p className="mt-2 text-2xl font-semibold tabular-nums tracking-tight text-slate-900 dark:text-slate-50">
                {formatMoney(balances.totalExpenseMinor, group.currency)}
              </p>
              <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                {balances.expenseCount} active {balances.expenseCount === 1 ? 'expense' : 'expenses'}
              </p>
            </div>
            <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-brand-50 text-brand-600 dark:bg-brand-500/10 dark:text-brand-300">
              <Wallet className="h-5 w-5" aria-hidden="true" />
            </span>
          </div>
        </Card>
        <Card className="p-5">
          <div className="flex items-start justify-between">
            <div>
              <p className="text-xs font-medium uppercase tracking-wide text-slate-500 dark:text-slate-400">Outstanding</p>
              <p className="mt-2 text-2xl font-semibold tabular-nums tracking-tight text-amber-600 dark:text-amber-400">
                {formatMoney(balances.totalOutstandingMinor, group.currency)}
              </p>
              <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">Still to be settled between members</p>
            </div>
            <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-amber-50 text-amber-600 dark:bg-amber-500/10 dark:text-amber-300">
              <Scale className="h-5 w-5" aria-hidden="true" />
            </span>
          </div>
        </Card>
        <Card className="p-5">
          <div className="flex items-start justify-between">
            <div>
              <p className="text-xs font-medium uppercase tracking-wide text-slate-500 dark:text-slate-400">Your balance</p>
              <p className="mt-2 text-2xl font-semibold tracking-tight">
                <NetBalance minor={myNet} currency={group.currency} />
              </p>
              <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                {myNet > 0 ? 'You should receive this amount' : myNet < 0 ? 'You need to pay this amount' : 'You are settled up'}
              </p>
            </div>
            <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-emerald-50 text-emerald-600 dark:bg-emerald-500/10 dark:text-emerald-300">
              {myNet >= 0 ? <TrendingUp className="h-5 w-5" aria-hidden="true" /> : <TrendingDown className="h-5 w-5" aria-hidden="true" />}
            </span>
          </div>
        </Card>
        <Card className="p-5">
          <div className="flex items-start justify-between">
            <div>
              <p className="text-xs font-medium uppercase tracking-wide text-slate-500 dark:text-slate-400">Members</p>
              <p className="mt-2 text-2xl font-semibold tabular-nums tracking-tight text-slate-900 dark:text-slate-50">
                {group.memberCount}
              </p>
              <Link
                to={`/groups/${group.id}/members`}
                className="mt-1 inline-flex items-center gap-1 text-xs font-medium text-brand-600 hover:text-brand-700 dark:text-brand-300"
              >
                Manage members <ArrowRight className="h-3 w-3" aria-hidden="true" />
              </Link>
            </div>
            <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-sky-50 text-sky-600 dark:bg-sky-500/10 dark:text-sky-300">
              <Users className="h-5 w-5" aria-hidden="true" />
            </span>
          </div>
        </Card>
      </div>

      {group.pendingSettlementId !== null && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-900 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-200">
          <span className="flex items-center gap-2">
            <HandCoins className="h-4 w-4 shrink-0" aria-hidden="true" />
            A settlement plan is waiting for confirmation. It is only a suggestion until a member confirms it.
          </span>
          <Link to={`/groups/${group.id}/settlements`}>
            <Button variant="secondary" size="sm">
              Review settlement
            </Button>
          </Link>
        </div>
      )}

      <div className="grid gap-4 xl:grid-cols-5">
        <Card className="xl:col-span-3">
          <CardHeader
            title="Balances snapshot"
            subtitle="Net = total paid − total share. Positive means the member should receive money."
            icon={<Scale className="h-4 w-4" aria-hidden="true" />}
            action={
              <Link to={`/groups/${group.id}/balances`}>
                <Button variant="ghost" size="sm">
                  Full balances
                </Button>
              </Link>
            }
          />
          {balances.balances.length === 0 ? (
            <div className="p-5">
              <EmptyState title="No members" description="Add members to start tracking expenses." />
            </div>
          ) : (
            <ul className="divide-y divide-slate-100 dark:divide-slate-800">
              {balances.balances.map((entry) => {
                const width = Math.max(4, Math.round((Math.abs(entry.netBalanceMinor) / maxAbs) * 100));
                return (
                  <li key={entry.userId} className="flex items-center gap-4 px-5 py-3.5">
                    <div className="w-36 shrink-0 sm:w-44">
                      <p className="truncate text-sm font-medium text-slate-900 dark:text-slate-100">
                        {entry.name}
                        {entry.userId === user?.id && <span className="ml-1 text-xs text-slate-400">(you)</span>}
                      </p>
                      <p className="text-xs text-slate-500 dark:text-slate-400">
                        paid {formatMoney(entry.paidMinor, group.currency)}
                      </p>
                    </div>
                    <div className="hidden h-2 flex-1 overflow-hidden rounded-full bg-slate-100 dark:bg-slate-800 sm:block">
                      <div
                        className={cx(
                          'h-full rounded-full',
                          entry.netBalanceMinor > 0 ? 'bg-emerald-500' : entry.netBalanceMinor < 0 ? 'bg-rose-500' : 'bg-slate-300 dark:bg-slate-700',
                        )}
                        style={{ width: `${entry.netBalanceMinor === 0 ? 4 : width}%` }}
                      />
                    </div>
                    <div className="w-28 shrink-0 text-right text-sm font-semibold tabular-nums sm:w-32">
                      <NetBalance minor={entry.netBalanceMinor} currency={group.currency} />
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
          {balances.balances.length > 0 && (
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-slate-100 px-5 py-3 text-xs text-slate-500 dark:border-slate-800 dark:text-slate-400">
              <span>
                {creditors.length} {creditors.length === 1 ? 'creditor' : 'creditors'} · {debtors.length}{' '}
                {debtors.length === 1 ? 'debtor' : 'debtors'}
              </span>
              <Link
                to={`/groups/${group.id}/settlements`}
                className="inline-flex items-center gap-1 font-semibold text-brand-600 hover:text-brand-700 dark:text-brand-300"
              >
                Get settlement plan <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
            </div>
          )}
        </Card>

        <Card className="xl:col-span-2">
          <CardHeader
            title="Recent expenses"
            subtitle="Five latest active expenses"
            icon={<Receipt className="h-4 w-4" aria-hidden="true" />}
            action={
              <Link to={`/groups/${group.id}/expenses`}>
                <Button variant="ghost" size="sm">
                  View all
                </Button>
              </Link>
            }
          />
          {recentError && (
            <div className="p-4">
              <ErrorBanner message={recentError} onRetry={() => void loadRecent()} />
            </div>
          )}
          {!recent && !recentError && <PageLoader label="Loading expenses…" />}
          {recent && recent.length === 0 && (
            <div className="p-5">
              <EmptyState
                title="No expenses yet"
                description="Record the first shared expense and balances will appear here."
                action={
                  <Link to={`/groups/${group.id}/expenses/new`}>
                    <Button size="sm">Add expense</Button>
                  </Link>
                }
              />
            </div>
          )}
          {recent && recent.length > 0 && (
            <ul className="divide-y divide-slate-100 dark:divide-slate-800">
              {recent.map((expense) => (
                <li key={expense.id} className="flex items-start gap-3 px-5 py-3.5">
                  <span
                    className="mt-1 h-8 w-1.5 shrink-0 rounded-full"
                    style={{ backgroundColor: CATEGORY_COLORS[expense.category] }}
                    aria-hidden="true"
                  />
                  <div className="min-w-0 flex-1">
                    <div className="flex items-start justify-between gap-3">
                      <p className="truncate text-sm font-medium text-slate-900 dark:text-slate-100">{expense.description}</p>
                      <p className="shrink-0 text-sm font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                        {formatMoney(expense.amountMinor, group.currency)}
                      </p>
                    </div>
                    <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                      {CATEGORY_LABELS[expense.category]} · {SPLIT_TYPE_LABELS[expense.splitType]} · {formatDate(expense.expenseDate)}
                    </p>
                    <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                      Paid by {expense.payers.map((payer) => payer.name).join(', ')}
                      {expense.revision > 1 && (
                        <Badge tone="info" className="ml-2 normal-case tracking-normal">
                          corrected r{expense.revision}
                        </Badge>
                      )}
                    </p>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      <Card className="p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">Who owes whom</h2>
            <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
              {debtors.length === 0
                ? 'All balances are zero. Nothing to settle.'
                : `${debtors.map((entry) => entry.name).join(', ')} ${debtors.length === 1 ? 'owes' : 'owe'} money to ${creditors.map((entry) => entry.name).join(', ')}.`}
            </p>
          </div>
          {debtors.length > 0 && (
            <Link to={`/groups/${group.id}/settlements`}>
              <Button>
                <HandCoins className="h-4 w-4" aria-hidden="true" />
                Suggest transfers
              </Button>
            </Link>
          )}
        </div>
        {debtors.length > 0 && (
          <div className="mt-4 flex flex-wrap gap-2">
            {debtors.map((debtor) => (
              <Badge key={debtor.userId} tone="danger">
                {debtor.name} owes {formatMoney(Math.abs(debtor.netBalanceMinor), group.currency)}
              </Badge>
            ))}
            {creditors.map((creditor) => (
              <Badge key={creditor.userId} tone="success">
                {creditor.name} gets {formatSignedMoney(creditor.netBalanceMinor, group.currency)}
              </Badge>
            ))}
          </div>
        )}
      </Card>

      {group.myRole === 'ADMIN' && (
        <div className="flex justify-end">
          <Button variant="secondary" onClick={openEdit}>
            <Pencil className="h-4 w-4" aria-hidden="true" />
            Edit group details
          </Button>
        </div>
      )}

      <Modal open={editOpen} title="Edit group details" onClose={() => setEditOpen(false)}>
        <form onSubmit={onSaveEdit} noValidate className="space-y-4">
          {editError && <ErrorBanner message={editError} />}
          <Field label="Group name" htmlFor="edit-group-name">
            <Input
              id="edit-group-name"
              value={name}
              onChange={(event) => setName(event.target.value)}
              maxLength={120}
              autoFocus
            />
          </Field>
          <Field label="Description (optional)" htmlFor="edit-group-description">
            <Textarea
              id="edit-group-description"
              value={description}
              onChange={(event) => setDescription(event.target.value)}
              maxLength={500}
            />
          </Field>
          <p className="text-xs text-slate-500 dark:text-slate-400">
            The currency ({group.currency}) cannot be changed after creation because existing expenses use it.
          </p>
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="secondary" onClick={() => setEditOpen(false)}>
              Cancel
            </Button>
            <Button type="submit" loading={saving}>
              Save changes
            </Button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
