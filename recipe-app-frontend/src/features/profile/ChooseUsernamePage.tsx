import { useState, type FormEvent } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { updateMe } from '@/api/users';
import { useAuth } from '@/auth/AuthProvider';
import { ApiError } from '@/api/client';
import { Button } from '@/components/ui';
import { AuthCard, FormError } from '@/features/auth/AuthCard';
import { UsernameField } from './UsernameField';

/** Where a person with no username lands, from any page; saving returns them to the page they were on. */
export default function ChooseUsernamePage() {
  const { profile, setProfile } = useAuth();
  const [username, setUsername] = useState('');
  const [valid, setValid] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const navigate = useNavigate();
  const from = (useLocation().state as { from?: string } | null)?.from ?? '/';

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (!profile) return;
    setBusy(true);
    setError(null);
    try {
      const updated = await updateMe({ firstName: profile.firstName, lastName: profile.lastName, username });
      setProfile(updated);
      navigate(from, { replace: true });
    } catch (err) {
      setError(err instanceof ApiError ? err.detail : 'Something went wrong');
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthCard title="Pick a username.">
      <form onSubmit={onSubmit} className="space-y-4">
        <UsernameField value={username} onChange={setUsername} onValidChange={setValid} />
        {error && <FormError>{error}</FormError>}
        <Button type="submit" disabled={busy || !valid} className="mt-2 w-full">Save</Button>
      </form>
    </AuthCard>
  );
}
