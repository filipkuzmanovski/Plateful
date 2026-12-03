import { useState } from 'react';
import { Ban } from 'lucide-react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { ApiError } from '@/api/client';
import { block } from '@/api/follows';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import type { UserDisplay } from '@/lib/types';
import { userLabel } from './UserBadge';

/** A "Block @name" menu entry with its confirm dialog. `onBlocked` runs once the block is saved. */
export function BlockDialog({ user, onBlocked }: { user: UserDisplay; onBlocked: () => void }) {
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const label = userLabel(user);

  const blocking = useMutation({
    mutationFn: () => block(user.id),
    onSuccess: () => {
      setOpen(false);
      void queryClient.invalidateQueries({ queryKey: ['user', user.id] });
      onBlocked();
    },
    onError: (e) => {
      setOpen(false);
      toast.error(e instanceof ApiError ? e.detail : 'Something went wrong');
    },
  });

  return (
    <>
      <button
        type="button"
        onClick={() => setOpen(true)}
        className="flex min-h-11 w-full items-center gap-2.5 rounded-lg px-3 text-left text-[15px] text-ink transition-colors hover:bg-tint"
      >
        <Ban aria-hidden="true" className="size-4 text-ink-soft" />
        Block {label}
      </button>
      <ConfirmDialog
        open={open}
        title={`Block ${label}?`}
        description="They won't be able to see your posts, comments or profile, and you won't see theirs. They won't be told."
        confirmLabel="Block"
        busy={blocking.isPending}
        onConfirm={() => blocking.mutate()}
        onCancel={() => setOpen(false)}
      />
    </>
  );
}
