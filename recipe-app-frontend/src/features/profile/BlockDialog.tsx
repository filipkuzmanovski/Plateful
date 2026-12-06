import { useRef, useState } from 'react';
import { Ban } from 'lucide-react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { ApiError } from '@/api/client';
import { block } from '@/api/follows';
import { useAuth } from '@/auth/AuthProvider';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import type { UserDisplay } from '@/lib/types';
import { userLabel } from './UserBadge';

/** A "Block @name" menu entry with its confirm dialog. `onBlocked` runs once the block is saved. */
export function BlockDialog({ user, onBlocked }: { user: UserDisplay; onBlocked: () => void }) {
  const queryClient = useQueryClient();
  const { profile: me } = useAuth();
  const [open, setOpen] = useState(false);
  const label = userLabel(user);
  const entry = useRef<HTMLButtonElement>(null);
  // The confirm dialog has no Radix trigger, so it cannot hand focus back; do it here once it has unmounted.
  const close = () => {
    setOpen(false);
    setTimeout(() => entry.current?.focus(), 0);
  };

  const blocking = useMutation({
    mutationFn: () => block(user.id),
    onSuccess: () => {
      setOpen(false);
      // First, so the feed can filter its loaded list in place before it is marked stale below.
      onBlocked();
      // Blocking drops follows both ways and hides the person's posts, so everything that lists them is stale.
      for (const key of [['user', user.id], ['user', me?.id], ['userPosts'], ['userRecipes'], ['followers'], ['following'], ['notifications']]) {
        void queryClient.invalidateQueries({ queryKey: key });
      }
      // The feed is only marked stale: refetching an open feed would start it over under the viewer. It loads
      // fresh next time; the feed page drops the person's posts from the list it already has (onBlocked).
      void queryClient.invalidateQueries({ queryKey: ['feed'], refetchType: 'none' });
    },
    onError: (e) => {
      close();
      toast.error(e instanceof ApiError ? e.detail : 'Something went wrong');
    },
  });

  return (
    <>
      <button
        type="button"
        ref={entry}
        onClick={() => setOpen(true)}
        className="flex min-h-11 w-full items-center gap-2.5 rounded-lg px-3 text-left text-[15px] text-ink transition-colors hover:bg-tint"
      >
        <Ban aria-hidden="true" className="size-4 text-ink-soft" />
        Block {label}
      </button>
      <ConfirmDialog
        open={open}
        title={`Block ${label}?`}
        description="They won't be able to see your posts, comments or profile, and you won't see theirs. The exception is old comments on your own posts and recipes, which you can still delete. They won't be told."
        confirmLabel="Block"
        busy={blocking.isPending}
        onConfirm={() => blocking.mutate()}
        onCancel={close}
      />
    </>
  );
}
