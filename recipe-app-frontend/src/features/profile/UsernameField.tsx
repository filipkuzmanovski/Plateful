import { useEffect, useId, useState } from 'react';
import { checkUsername } from '@/api/users';
import { TextInput } from '@/components/ui';

export const USERNAME_HELP =
  'This is the name people see on your posts, recipes and comments. Your real name stays private.';

const FORMAT_MESSAGE = '3 to 20 characters: letters, numbers, dots and underscores.';
const REASON_MESSAGES: Record<'format' | 'reserved' | 'taken', string> = {
  format: FORMAT_MESSAGE,
  reserved: "That username isn't available.",
  taken: 'That username is taken.',
};
const FORMAT = /^(?!\.)(?!.*\.\.)(?!.*\.$)[A-Za-z0-9._]{3,20}$/;

type Check = { value: string; message: string | null };

/**
 * The username input with its help text and a live (300 ms debounced) availability check.
 * `onValidChange` reports whether the current value may be saved; the person's own `current` name always may, in any capitalisation.
 */
export function UsernameField({
  value,
  onChange,
  current,
  onValidChange,
}: {
  value: string;
  onChange: (value: string) => void;
  current?: string | null;
  onValidChange?: (valid: boolean) => void;
}) {
  const id = useId();
  // The last finished check; it only counts while it still describes the current value.
  const [check, setCheck] = useState<Check | null>(null);

  // Unchanged, or only the capitals changed: it is still my own name, so the server's "taken" does not apply.
  const isCurrent = !!current && value.toLowerCase() === current.toLowerCase();
  const localMessage = value === '' || isCurrent ? null : FORMAT.test(value) ? null : FORMAT_MESSAGE;

  useEffect(() => {
    if (value === '' || isCurrent || localMessage) return;
    let stale = false;
    const timer = setTimeout(() => {
      checkUsername(value)
        .then((r) => { if (!stale) setCheck({ value, message: r.available ? null : REASON_MESSAGES[r.reason ?? 'taken'] }); })
        .catch(() => { if (!stale) setCheck({ value, message: null }); }); // the backend still enforces it on save
    }, 300);
    return () => { stale = true; clearTimeout(timer); };
  }, [value, isCurrent, localMessage]);

  const checked = check && check.value === value ? check : null;
  const message = localMessage ?? checked?.message ?? null;
  const valid = value !== '' && (isCurrent || (!localMessage && checked !== null && checked.message === null));

  useEffect(() => { onValidChange?.(valid); }, [valid, onValidChange]);

  return (
    <div>
      <label htmlFor={id} className="mb-1.5 block text-[15px] font-semibold text-ink">Username</label>
      <TextInput
        id={id}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        required
        maxLength={20}
        autoCapitalize="none"
        autoComplete="username"
        spellCheck={false}
        aria-describedby={`${id}-help`}
        aria-invalid={message ? true : undefined}
      />
      <p id={`${id}-help`} className="mt-1.5 text-[13px] text-ink-soft">{USERNAME_HELP}</p>
      {message && <p role="alert" className="mt-1.5 text-[13px] font-medium text-danger">{message}</p>}
    </div>
  );
}
