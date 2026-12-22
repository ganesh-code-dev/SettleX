import { useEffect, useState, type FormEvent } from 'react';
import { LogOut, Mail, Save, ShieldCheck, UserRound } from 'lucide-react';
import { usersApi } from '../api/endpoints';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { CURRENCIES, errorMessage, formatDate } from '../lib/format';
import {
  Avatar,
  Badge,
  Button,
  Card,
  CardHeader,
  ErrorBanner,
  Field,
  Input,
  Select,
} from '../components/ui';

export default function ProfilePage() {
  const { user, updateUser, logout } = useAuth();
  const toast = useToast();

  const [name, setName] = useState(user?.name ?? '');
  const [currency, setCurrency] = useState(user?.currency ?? 'INR');
  const [error, setError] = useState<string | null>(null);
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [loggingOut, setLoggingOut] = useState(false);

  useEffect(() => {
    if (user) {
      setName(user.name);
      setCurrency(user.currency);
    }
  }, [user]);

  if (!user) {
    return null;
  }

  const dirty = name.trim() !== user.name || currency !== user.currency;

  const onSubmit = async (event: FormEvent) => {
    event.preventDefault();
    setError(null);
    setFieldError(null);
    const trimmed = name.trim();
    if (trimmed.length < 2) {
      setFieldError('Name must be at least 2 characters.');
      return;
    }
    if (trimmed.length > 100) {
      setFieldError('Name must be 100 characters or fewer.');
      return;
    }
    setSaving(true);
    try {
      const updated = await usersApi.updateMe({ name: trimmed, currency });
      updateUser(updated);
      toast.success('Profile updated.');
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setSaving(false);
    }
  };

  const onLogout = async () => {
    setLoggingOut(true);
    try {
      await logout();
    } finally {
      setLoggingOut(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-slate-900 dark:text-slate-50 sm:text-[28px]">Profile</h1>
          <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
            Your name and preferred currency are used across the dashboard and groups.
          </p>
        </div>
      </div>

      <div className="grid gap-6 xl:grid-cols-3">
        <Card className="p-5 xl:col-span-1">
          <div className="flex items-center gap-4">
            <Avatar name={user.name} />
            <div className="min-w-0">
              <p className="truncate text-base font-semibold text-slate-900 dark:text-slate-100">{user.name}</p>
              <p className="truncate text-sm text-slate-500 dark:text-slate-400">{user.email}</p>
            </div>
          </div>
          <dl className="mt-5 space-y-3 text-sm">
            <div className="flex items-center justify-between gap-2">
              <dt className="text-slate-500 dark:text-slate-400">Role</dt>
              <dd>
                <Badge tone={user.role === 'GROUP_ADMIN' ? 'info' : 'neutral'}>
                  {user.role === 'GROUP_ADMIN' ? 'Group admin' : 'User'}
                </Badge>
              </dd>
            </div>
            <div className="flex items-center justify-between gap-2">
              <dt className="text-slate-500 dark:text-slate-400">Preferred currency</dt>
              <dd className="font-medium text-slate-900 dark:text-slate-100">{user.currency}</dd>
            </div>
            <div className="flex items-center justify-between gap-2">
              <dt className="text-slate-500 dark:text-slate-400">Member since</dt>
              <dd className="font-medium text-slate-900 dark:text-slate-100">{formatDate(user.createdAt)}</dd>
            </div>
          </dl>
          <p className="mt-5 flex items-start gap-2 rounded-xl bg-slate-50 px-3 py-2.5 text-xs leading-relaxed text-slate-600 dark:bg-slate-800/50 dark:text-slate-300">
            <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-brand-500" aria-hidden="true" />
            {user.role === 'GROUP_ADMIN'
              ? 'You can create groups, update group details and manage members in groups you administer.'
              : 'You can join groups and record expenses. When you create a group, you become its group admin.'}
          </p>
        </Card>

        <Card className="xl:col-span-2">
          <CardHeader title="Account details" subtitle="Update your display name and preferred currency" icon={<UserRound className="h-4 w-4" aria-hidden="true" />} />
          <form onSubmit={onSubmit} noValidate className="space-y-4 p-5">
            {error && <ErrorBanner message={error} />}

            <Field label="Email" htmlFor="profile-email" hint="Your email is used to sign in and to be added to groups. It cannot be changed here.">
              <div className="relative">
                <Mail className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" aria-hidden="true" />
                <Input id="profile-email" value={user.email} disabled className="pl-9" />
              </div>
            </Field>

            <Field label="Full name" htmlFor="profile-name" error={fieldError ?? undefined}>
              <Input
                id="profile-name"
                value={name}
                onChange={(event) => setName(event.target.value)}
                maxLength={100}
                invalid={Boolean(fieldError)}
              />
            </Field>

            <Field
              label="Preferred currency"
              htmlFor="profile-currency"
              hint="The dashboard groups totals in this currency. It never converts other currencies."
            >
              <Select id="profile-currency" value={currency} onChange={(event) => setCurrency(event.target.value)}>
                {CURRENCIES.map((code) => (
                  <option key={code} value={code}>
                    {code}
                  </option>
                ))}
              </Select>
            </Field>

            <div className="flex flex-wrap items-center justify-between gap-3 pt-2">
              <Button type="submit" loading={saving} disabled={!dirty}>
                <Save className="h-4 w-4" aria-hidden="true" />
                Save changes
              </Button>
              {!dirty && <span className="text-xs text-slate-500 dark:text-slate-400">No unsaved changes.</span>}
            </div>
          </form>
        </Card>
      </div>

      <Card className="p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">Session</h2>
            <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
              Signing out revokes your current access token on the server until it expires.
            </p>
          </div>
          <Button variant="secondary" onClick={() => void onLogout()} loading={loggingOut}>
            <LogOut className="h-4 w-4" aria-hidden="true" />
            Sign out
          </Button>
        </div>
      </Card>
    </div>
  );
}
