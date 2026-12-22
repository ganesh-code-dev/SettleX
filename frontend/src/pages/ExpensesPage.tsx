import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import {
  ChevronLeft,
  ChevronRight,
  Eye,
  Pencil,
  Plus,
  RotateCcw,
  Search,
  Receipt,
} from 'lucide-react';
import { expensesApi } from '../api/endpoints';
import type { ExpenseCategory, ExpenseResponse, ExpenseStatus, PageResponse } from '../api/types';
import { useGroupContext } from '../components/GroupLayout';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import {
  CATEGORIES,
  CATEGORY_COLORS,
  CATEGORY_LABELS,
  SPLIT_TYPE_LABELS,
  errorMessage,
  formatDate,
  formatDateTime,
  formatMoney,
  formatPercentBps,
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
  Textarea,
  cx,
} from '../components/ui';

const PAGE_SIZE = 8;

const SORT_OPTIONS = [
  { value: 'expenseDate:desc', label: 'Newest expense date' },
  { value: 'expenseDate:asc', label: 'Oldest expense date' },
  { value: 'amountMinor:desc', label: 'Largest amount' },
  { value: 'amountMinor:asc', label: 'Smallest amount' },
  { value: 'createdAt:desc', label: 'Recently added' },
];

export default function ExpensesPage() {
  const { group } = useGroupContext();
  const { user } = useAuth();
  const toast = useToast();

  const [data, setData] = useState<PageResponse<ExpenseResponse> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [page, setPage] = useState(0);
  const [sortValue, setSortValue] = useState('expenseDate:desc');
  const [category, setCategory] = useState<ExpenseCategory | ''>('');
  const [status, setStatus] = useState<ExpenseStatus | ''>('');
  const [searchInput, setSearchInput] = useState('');
  const [searchQuery, setSearchQuery] = useState('');

  const [detail, setDetail] = useState<ExpenseResponse | null>(null);
  const [reverseTarget, setReverseTarget] = useState<ExpenseResponse | null>(null);
  const [reverseReason, setReverseReason] = useState('');
  const [reverseError, setReverseError] = useState<string | null>(null);
  const [reversing, setReversing] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    const [sort, direction] = sortValue.split(':') as [string, 'asc' | 'desc'];
    try {
      const result = await expensesApi.list(group.id, {
        page,
        size: PAGE_SIZE,
        sort,
        direction,
        category: category || undefined,
        status: status || undefined,
        q: searchQuery || undefined,
      });
      setData(result);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [group.id, page, sortValue, category, status, searchQuery]);

  useEffect(() => {
    void load();
  }, [load]);

  const canManage = (expense: ExpenseResponse) =>
    expense.status === 'ACTIVE' && (expense.createdBy === user?.id || group.myRole === 'ADMIN');

  const onSearch = (event: FormEvent) => {
    event.preventDefault();
    setPage(0);
    setSearchQuery(searchInput.trim());
  };

  const clearFilters = () => {
    setSearchInput('');
    setSearchQuery('');
    setCategory('');
    setStatus('');
    setSortValue('expenseDate:desc');
    setPage(0);
  };

  const openReverse = (expense: ExpenseResponse) => {
    setReverseReason('');
    setReverseError(null);
    setReverseTarget(expense);
  };

  const onConfirmReverse = async () => {
    if (!reverseTarget) return;
    setReverseError(null);
    const reason = reverseReason.trim();
    if (!reason) {
      setReverseError('A reason is required to reverse an expense.');
      return;
    }
    setReversing(true);
    try {
      await expensesApi.reverse(reverseTarget.id, reason);
      toast.success(`"${reverseTarget.description}" was reversed. Balances now exclude it.`);
      setReverseTarget(null);
      await load();
    } catch (err) {
      setReverseError(errorMessage(err));
    } finally {
      setReversing(false);
    }
  };

  const hasFilters = Boolean(category || status || searchQuery || sortValue !== 'expenseDate:desc');
  const currency = group.currency;

  return (
    <div className="space-y-4">
      <Card className="p-4">
        <form onSubmit={onSearch} className="grid gap-3 md:grid-cols-2 xl:grid-cols-5">
          <div className="relative xl:col-span-2">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" aria-hidden="true" />
            <Input
              aria-label="Search expenses by description"
              placeholder="Search by description…"
              className="pl-9"
              value={searchInput}
              onChange={(event) => setSearchInput(event.target.value)}
            />
          </div>
          <Select
            aria-label="Filter by category"
            value={category}
            onChange={(event) => {
              setCategory(event.target.value as ExpenseCategory | '');
              setPage(0);
            }}
          >
            <option value="">All categories</option>
            {CATEGORIES.map((value) => (
              <option key={value} value={value}>
                {CATEGORY_LABELS[value]}
              </option>
            ))}
          </Select>
          <Select
            aria-label="Filter by status"
            value={status}
            onChange={(event) => {
              setStatus(event.target.value as ExpenseStatus | '');
              setPage(0);
            }}
          >
            <option value="">All statuses</option>
            <option value="ACTIVE">Active</option>
            <option value="REVERSED">Reversed</option>
          </Select>
          <div className="flex gap-2">
            <Select
              aria-label="Sort expenses"
              value={sortValue}
              onChange={(event) => {
                setSortValue(event.target.value);
                setPage(0);
              }}
              className="flex-1"
            >
              {SORT_OPTIONS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </Select>
            <Button type="submit" variant="secondary" aria-label="Apply search">
              <Search className="h-4 w-4" aria-hidden="true" />
            </Button>
          </div>
        </form>
      </Card>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-slate-500 dark:text-slate-400">
          {data ? `${data.totalElements} ${data.totalElements === 1 ? 'expense' : 'expenses'} found` : 'Loading…'}
          {hasFilters && (
            <button
              type="button"
              onClick={clearFilters}
              className="ml-3 text-xs font-semibold text-brand-600 hover:text-brand-700 dark:text-brand-300"
            >
              Clear filters
            </button>
          )}
        </p>
        <Link to={`/groups/${group.id}/expenses/new`}>
          <Button size="sm">
            <Plus className="h-4 w-4" aria-hidden="true" />
            Add expense
          </Button>
        </Link>
      </div>

      {error && <ErrorBanner message={error} onRetry={() => void load()} />}
      {loading && !data && <PageLoader label="Loading expenses…" />}

      {data && data.content.length === 0 && !loading && (
        <Card className="p-6">
          <EmptyState
            icon={<Receipt className="h-5 w-5" aria-hidden="true" />}
            title={hasFilters ? 'No expenses match these filters' : 'No expenses yet'}
            description={
              hasFilters
                ? 'Try a different search, category or status.'
                : 'Record the first shared expense. You can split it equally, exactly, by percentage or by custom shares.'
            }
            action={
              hasFilters ? (
                <Button variant="secondary" onClick={clearFilters}>
                  Clear filters
                </Button>
              ) : (
                <Link to={`/groups/${group.id}/expenses/new`}>
                  <Button>
                    <Plus className="h-4 w-4" aria-hidden="true" />
                    Add expense
                  </Button>
                </Link>
              )
            }
          />
        </Card>
      )}

      {data && data.content.length > 0 && (
        <Card className={cx('overflow-hidden transition-opacity', loading && 'opacity-60')}>
          <CardHeader
            title="Expense history"
            subtitle="Corrections keep a revision number and a full audit snapshot; reversals stay in history"
            icon={<Receipt className="h-4 w-4" aria-hidden="true" />}
          />
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {data.content.map((expense) => (
              <li key={expense.id} className="px-5 py-4">
                <div className="flex flex-wrap items-start gap-3">
                  <span
                    className="mt-1 h-10 w-1.5 shrink-0 rounded-full"
                    style={{ backgroundColor: CATEGORY_COLORS[expense.category] }}
                    aria-hidden="true"
                  />
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <h3
                        className={cx(
                          'truncate text-sm font-semibold',
                          expense.status === 'REVERSED'
                            ? 'text-slate-400 line-through dark:text-slate-500'
                            : 'text-slate-900 dark:text-slate-100',
                        )}
                      >
                        {expense.description}
                      </h3>
                      <Badge tone={expense.status === 'ACTIVE' ? 'success' : 'neutral'}>
                        {expense.status === 'ACTIVE' ? 'Active' : 'Reversed'}
                      </Badge>
                      {expense.revision > 1 && <Badge tone="info">Revision {expense.revision}</Badge>}
                    </div>
                    <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                      {CATEGORY_LABELS[expense.category]} · {SPLIT_TYPE_LABELS[expense.splitType]} · {formatDate(expense.expenseDate)} ·
                      added by {expense.createdByName}
                    </p>
                    <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                      Paid by {expense.payers.map((payer) => `${payer.name} ${formatMoney(payer.amountMinor, currency)}`).join(', ')}
                    </p>
                    {expense.status === 'REVERSED' && expense.reversalReason && (
                      <p className="mt-1 text-xs text-amber-700 dark:text-amber-400">
                        Reversed {formatDateTime(expense.reversedAt)}: {expense.reversalReason}
                      </p>
                    )}
                  </div>
                  <div className="flex flex-col items-end gap-2">
                    <p
                      className={cx(
                        'text-base font-semibold tabular-nums',
                        expense.status === 'REVERSED'
                          ? 'text-slate-400 line-through dark:text-slate-500'
                          : 'text-slate-900 dark:text-slate-100',
                      )}
                    >
                      {formatMoney(expense.amountMinor, currency)}
                    </p>
                    <div className="flex flex-wrap items-center justify-end gap-1.5">
                      <Button variant="ghost" size="sm" onClick={() => setDetail(expense)}>
                        <Eye className="h-3.5 w-3.5" aria-hidden="true" />
                        Details
                      </Button>
                      {canManage(expense) && (
                        <>
                          <Link to={`/groups/${group.id}/expenses/${expense.id}/edit`}>
                            <Button variant="ghost" size="sm">
                              <Pencil className="h-3.5 w-3.5" aria-hidden="true" />
                              Correct
                            </Button>
                          </Link>
                          <Button
                            variant="ghost"
                            size="sm"
                            onClick={() => openReverse(expense)}
                            className="text-rose-600 hover:bg-rose-50 dark:text-rose-400 dark:hover:bg-rose-950/50"
                          >
                            <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                            Reverse
                          </Button>
                        </>
                      )}
                    </div>
                  </div>
                </div>
              </li>
            ))}
          </ul>
          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 px-5 py-3 text-sm dark:border-slate-800">
            <p className="text-xs text-slate-500 dark:text-slate-400">
              Page {data.page + 1} of {Math.max(1, data.totalPages)} · {data.totalElements} total
            </p>
            <div className="flex items-center gap-2">
              <Button
                variant="secondary"
                size="sm"
                onClick={() => setPage((current) => Math.max(0, current - 1))}
                disabled={data.page === 0 || loading}
              >
                <ChevronLeft className="h-4 w-4" aria-hidden="true" />
                Previous
              </Button>
              <Button
                variant="secondary"
                size="sm"
                onClick={() => setPage((current) => current + 1)}
                disabled={data.last || loading}
              >
                Next
                <ChevronRight className="h-4 w-4" aria-hidden="true" />
              </Button>
            </div>
          </div>
        </Card>
      )}

      <Modal open={detail !== null} title="Expense details" onClose={() => setDetail(null)} size="lg">
        {detail && (
          <div className="space-y-5">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div>
                <h3 className="text-base font-semibold text-slate-900 dark:text-slate-100">{detail.description}</h3>
                <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                  {CATEGORY_LABELS[detail.category]} · {SPLIT_TYPE_LABELS[detail.splitType]} · {formatDate(detail.expenseDate)}
                </p>
              </div>
              <div className="text-right">
                <p className="text-lg font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                  {formatMoney(detail.amountMinor, detail.currency)}
                </p>
                <Badge tone={detail.status === 'ACTIVE' ? 'success' : 'neutral'}>
                  {detail.status === 'ACTIVE' ? 'Active' : 'Reversed'}
                </Badge>
              </div>
            </div>

            <div>
              <h4 className="text-xs font-semibold uppercase tracking-wide text-slate-500 dark:text-slate-400">Payers</h4>
              <ul className="mt-2 divide-y divide-slate-100 rounded-xl border border-slate-200 dark:divide-slate-800 dark:border-slate-800">
                {detail.payers.map((payer) => (
                  <li key={payer.userId} className="flex items-center justify-between px-3.5 py-2.5 text-sm">
                    <span className="text-slate-700 dark:text-slate-300">{payer.name}</span>
                    <span className="font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                      {formatMoney(payer.amountMinor, detail.currency)}
                    </span>
                  </li>
                ))}
              </ul>
            </div>

            <div>
              <h4 className="text-xs font-semibold uppercase tracking-wide text-slate-500 dark:text-slate-400">Shares</h4>
              <ul className="mt-2 divide-y divide-slate-100 rounded-xl border border-slate-200 dark:divide-slate-800 dark:border-slate-800">
                {detail.splits.map((split) => (
                  <li key={split.userId} className="flex items-center justify-between gap-3 px-3.5 py-2.5 text-sm">
                    <span className="text-slate-700 dark:text-slate-300">{split.name}</span>
                    <span className="text-right">
                      <span className="font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                        {formatMoney(split.shareMinor, detail.currency)}
                      </span>
                      {split.percentageBp !== null && (
                        <span className="ml-2 text-xs text-slate-500">{formatPercentBps(split.percentageBp)}</span>
                      )}
                      {split.sharesUnits !== null && (
                        <span className="ml-2 text-xs text-slate-500">{split.sharesUnits} units</span>
                      )}
                    </span>
                  </li>
                ))}
              </ul>
            </div>

            <dl className="grid grid-cols-2 gap-3 text-xs text-slate-500 dark:text-slate-400">
              <div>
                <dt className="font-medium uppercase tracking-wide text-slate-400">Added by</dt>
                <dd className="mt-0.5 text-slate-700 dark:text-slate-300">
                  {detail.createdByName} · {formatDateTime(detail.createdAt)}
                </dd>
              </div>
              <div>
                <dt className="font-medium uppercase tracking-wide text-slate-400">Last updated</dt>
                <dd className="mt-0.5 text-slate-700 dark:text-slate-300">{formatDateTime(detail.updatedAt)}</dd>
              </div>
              <div>
                <dt className="font-medium uppercase tracking-wide text-slate-400">Revision</dt>
                <dd className="mt-0.5 text-slate-700 dark:text-slate-300">{detail.revision}</dd>
              </div>
              {detail.status === 'REVERSED' && (
                <div>
                  <dt className="font-medium uppercase tracking-wide text-slate-400">Reversed</dt>
                  <dd className="mt-0.5 text-slate-700 dark:text-slate-300">
                    {formatDateTime(detail.reversedAt)} · {detail.reversalReason}
                  </dd>
                </div>
              )}
            </dl>
          </div>
        )}
      </Modal>

      <Modal
        open={reverseTarget !== null}
        title="Reverse expense"
        onClose={() => setReverseTarget(null)}
        footer={
          <>
            <Button variant="secondary" onClick={() => setReverseTarget(null)}>
              Cancel
            </Button>
            <Button variant="danger" onClick={() => void onConfirmReverse()} loading={reversing}>
              Reverse expense
            </Button>
          </>
        }
      >
        {reverseError && (
          <div className="mb-3">
            <ErrorBanner message={reverseError} />
          </div>
        )}
        <p className="text-sm text-slate-600 dark:text-slate-300">
          Reversing <span className="font-semibold">{reverseTarget?.description}</span> keeps it in history as REVERSED and
          removes it from all balances. Any pending settlement suggestion becomes invalid. This cannot be undone.
        </p>
        <div className="mt-4">
          <Field label="Reason" htmlFor="reverse-reason">
            <Textarea
              id="reverse-reason"
              value={reverseReason}
              onChange={(event) => setReverseReason(event.target.value)}
              placeholder="For example: duplicate entry"
              maxLength={300}
            />
          </Field>
        </div>
      </Modal>
    </div>
  );
}
