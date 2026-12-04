import { forwardRef, useState, type FormEvent } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { updateMe } from '@/api/users';
import { ApiError } from '@/api/client';
import { useAuth } from '@/auth/AuthProvider';
import { Button, Field, TextInput } from '@/components/ui';
import { AvatarPicker } from './AvatarPicker';
import { BlockedList } from './BlockedList';
import { UsernameField } from './UsernameField';

export const NAME_PRIVACY = 'Only you and Plateful admins can see your name.';

const sectionCls = 'mt-6 max-w-3xl rounded-card border border-rule bg-surface p-5 sm:p-7';
const h2Cls = 'font-serif text-[22px] font-medium tracking-[-0.015em] text-ink';

/** Profile settings: photo, username, real names, and the blocked accounts list. */
export const ProfileSettings = forwardRef<HTMLHeadingElement>(function ProfileSettings(_props, headingRef) {
  const { profile, setProfile } = useAuth();
  const queryClient = useQueryClient();
  const [firstName, setFirstName] = useState(profile?.firstName ?? '');
  const [lastName, setLastName] = useState(profile?.lastName ?? '');
  const [username, setUsername] = useState(profile?.username ?? '');
  const [valid, setValid] = useState(true);
  const [busy, setBusy] = useState(false);

  if (!profile) return null;

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    try {
      const updated = await updateMe({ firstName, lastName, username });
      setProfile(updated);
      void queryClient.invalidateQueries(); // the username appears in author lines, comments, profiles
      toast.success('Profile updated');
    } catch (err) {
      toast.error(err instanceof ApiError ? err.detail : 'Something went wrong');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div id="settings">
      <section className={sectionCls} aria-labelledby="settings-heading">
        <h2 id="settings-heading" ref={headingRef} tabIndex={-1} className={`${h2Cls} focus:outline-none`}>Profile</h2>
        <p className="mt-1 text-[15px] text-ink-soft">Only your username is shown next to your recipes and comments.</p>
        <div className="mt-5"><AvatarPicker /></div>
        <form onSubmit={onSubmit} className="mt-6 grid gap-4">
          <UsernameField value={username} onChange={setUsername} current={profile.username} onValidChange={setValid} />
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="First name">
              <TextInput value={firstName} onChange={(e) => setFirstName(e.target.value)} required maxLength={255} />
            </Field>
            <Field label="Last name">
              <TextInput value={lastName} onChange={(e) => setLastName(e.target.value)} required maxLength={255} />
            </Field>
          </div>
          <p className="text-[13px] text-ink-soft">{NAME_PRIVACY}</p>
          <div><Button type="submit" disabled={busy || !valid}>Save profile</Button></div>
        </form>
      </section>

      <section className={sectionCls} aria-labelledby="blocked-heading">
        <h2 id="blocked-heading" className={h2Cls}>Blocked accounts</h2>
        <div className="mt-3"><BlockedList /></div>
      </section>
    </div>
  );
});
