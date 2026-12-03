import { useEffect, useId, useRef, useState } from 'react';
import { Ellipsis } from 'lucide-react';
import { ReportButton } from '@/features/reports/ReportButton';
import type { Profile } from '@/lib/types';
import { BlockDialog } from './BlockDialog';

/** The More menu on someone else's profile: Report and Block. */
export function ProfileMenu({ user }: { user: Profile }) {
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const menuId = useId();

  useEffect(() => {
    if (!open) return;
    const onPointer = (e: MouseEvent) => {
      const target = e.target as Element;
      // The report and block dialogs are portaled out of the menu; clicking inside them must not close it.
      if (ref.current && !ref.current.contains(target) && !target.closest('[role="dialog"]')) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !document.querySelector('[role="dialog"]')) {
        setOpen(false);
        trigger.current?.focus();
      }
    };
    document.addEventListener('mousedown', onPointer);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('mousedown', onPointer);
      document.removeEventListener('keydown', onKey);
    };
  }, [open]);

  return (
    <div ref={ref} className="relative">
      <button
        type="button"
        ref={trigger}
        aria-label="More"
        aria-expanded={open}
        aria-controls={menuId}
        onClick={() => setOpen((v) => !v)}
        className="inline-flex size-11 items-center justify-center rounded-full border border-field bg-surface text-ink transition-colors hover:bg-tint"
      >
        <Ellipsis aria-hidden="true" className="size-5" />
      </button>
      {/* Always mounted (just hidden), so the Report and Block dialogs keep their place and focus returns to their buttons. */}
      <div
        id={menuId}
        hidden={!open}
        className="absolute right-0 z-20 mt-2 w-52 rounded-card border border-rule bg-surface p-1.5 shadow-float">
          <ReportButton variant="inline" title="Report this profile" target={{ userId: user.id }} reported={false} />
          <BlockDialog user={user} onBlocked={() => setOpen(false)} />
      </div>
    </div>
  );
}
