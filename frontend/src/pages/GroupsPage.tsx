import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { FolderPlus, Plus, Users } from 'lucide-react';
import { groupsApi } from '../api/endpoints';
import type { GroupResponse } from '../api/types';
import { useToast } from '../context/ToastContext';
import { CURRENCIES, errorMessage, formatMoney } from '../lib/format';
import {
  Badge,
  Button,
  Card,
  EmptyState,
  ErrorBanner,
  Field,
  Input,
  Modal,
  NetBalance,
  PageHeader,
  PageLoader,
  Select,
  Textarea,
} from '../components/ui';

export default function GroupsPage() {
  const navigate = useNavigate();
  const toast = useToast();
  const [groups, setGroups] = useState<GroupResponse[] | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [modalOpen, setModalOpen] = useState(false);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [currency, setCurrency] = useState('INR');
  const [formError, setFormError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setGroups(await groupsApi.list());
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const openModal = () => {
    setName('');
    setDescription('');
    setCurrency('INR');
    setFormError(null);
    setModalOpen(true);
  };

  const onCreate = async (event: FormEvent) => {
    event.preventDefault();
    setFormError(null);
    const trimmedName = name.trim();
    if (trimmedName.length < 2) {
      setFormError('Group name must be at least 2 characters.');
      return;
    }
    if (trimmedName.length > 120) {
      setFormError('Group name must be 120 characters or fewer.');
      return;
    }
    setCreating(true);
    try {
      const created = await groupsApi.create({
        name: trimmedName,
        description: description.trim() || undefined,
        currency,
      });
      toast.success(`Group "${created.name}" created. You are its group admin.`);
      setModalOpen(false);
      navigate(`/groups/${created.id}`);
    } catch (err) {
      setFormError(errorMessage(err));
    } finally {
      setCreating(false);
    }
  };

  return (
    <div className="space-y-6">
      <PageHeader
        title="Groups"
        description="Trips, flats, teams and events. Every group keeps its own currency and ledger."
        actions={
          <Button onClick={openModal}>
            <Plus className="h-4 w-4" aria-hidden="true" />
            New group
          </Button>
        }
      />

      {loading && !groups && <PageLoader label="Loading groups…" />}
      {error && !groups && <ErrorBanner message={error} onRetry={() => void load()} />}
      {error && groups && <ErrorBanner message={error} onRetry={() => void load()} />}

      {groups && groups.length === 0 && (
        <Card className="p-6">
          <EmptyState
            icon={<FolderPlus className="h-5 w-5" aria-hidden="true" />}
            title="Create your first group"
            description="Add the people you share expenses with, then record who paid and who owes what."
            action={
              <Button onClick={openModal}>
                <Plus className="h-4 w-4" aria-hidden="true" />
                New group
              </Button>
            }
          />
        </Card>
      )}

      {groups && groups.length > 0 && (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {groups.map((group) => (
            <Link key={group.id} to={`/groups/${group.id}`} className="group block">
              <Card className="h-full p-5 transition group-hover:-translate-y-0.5 group-hover:border-brand-300 group-hover:shadow-pop dark:group-hover:border-brand-500/50">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <h3 className="truncate text-base font-semibold text-slate-900 dark:text-slate-100">{group.name}</h3>
                    <p className="mt-1 line-clamp-2 min-h-[2rem] text-sm text-slate-500 dark:text-slate-400">
                      {group.description ?? 'No description'}
                    </p>
                  </div>
                  <Badge tone="brand">{group.currency}</Badge>
                </div>

                <div className="mt-4 flex flex-wrap items-center gap-2 text-xs text-slate-500 dark:text-slate-400">
                  <span className="inline-flex items-center gap-1.5">
                    <Users className="h-3.5 w-3.5" aria-hidden="true" />
                    {group.memberCount} {group.memberCount === 1 ? 'member' : 'members'}
                  </span>
                  {group.myRole === 'ADMIN' && <Badge tone="info">Admin</Badge>}
                  {group.pendingSettlementId !== null && <Badge tone="warning">Settlement pending</Badge>}
                </div>

                <div className="mt-5 grid grid-cols-2 gap-3 border-t border-slate-100 pt-4 dark:border-slate-800">
                  <div>
                    <p className="text-[11px] font-medium uppercase tracking-wide text-slate-400">Total spend</p>
                    <p className="mt-1 text-sm font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                      {formatMoney(group.totalExpenseMinor, group.currency)}
                    </p>
                  </div>
                  <div className="text-right">
                    <p className="text-[11px] font-medium uppercase tracking-wide text-slate-400">Your balance</p>
                    <NetBalance minor={group.myNetBalanceMinor} currency={group.currency} className="mt-1 text-sm" />
                  </div>
                </div>
              </Card>
            </Link>
          ))}
        </div>
      )}

      <Modal open={modalOpen} title="Create a group" onClose={() => setModalOpen(false)}>
        <form onSubmit={onCreate} noValidate className="space-y-4">
          {formError && <ErrorBanner message={formError} />}
          <Field label="Group name" htmlFor="group-name" hint="For example: Goa Trip 2026, Flat 302, Office Lunch Club">
            <Input
              id="group-name"
              value={name}
              onChange={(event) => setName(event.target.value)}
              placeholder="Goa Trip 2026"
              maxLength={120}
              autoFocus
            />
          </Field>
          <Field label="Description (optional)" htmlFor="group-description">
            <Textarea
              id="group-description"
              value={description}
              onChange={(event) => setDescription(event.target.value)}
              placeholder="What is this group for?"
              maxLength={500}
            />
          </Field>
          <Field
            label="Currency"
            htmlFor="group-currency"
            hint="All expenses in this group use this currency. It cannot be mixed."
          >
            <Select id="group-currency" value={currency} onChange={(event) => setCurrency(event.target.value)}>
              {CURRENCIES.map((code) => (
                <option key={code} value={code}>
                  {code}
                </option>
              ))}
            </Select>
          </Field>
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="secondary" onClick={() => setModalOpen(false)}>
              Cancel
            </Button>
            <Button type="submit" loading={creating}>
              Create group
            </Button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
