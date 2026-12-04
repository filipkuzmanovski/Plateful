import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { ApiError } from '@/api/client';
import { follow, unfollow } from '@/api/follows';
import { useAuth } from '@/auth/AuthProvider';
import { useSignInGate } from '@/auth/useSignInGate';
import { onFollowChanged } from '@/features/feed/useFeed';
import type { Profile } from '@/lib/types';

const LIMIT = "You're following a lot of people today. Try again tomorrow.";

/** Follow / Following for a public profile; Following reads "Unfollow" on hover and keyboard focus. Optimistic, rolled back on error. */
export function FollowButton({ user }: { user: Profile }) {
  const queryClient = useQueryClient();
  const { signedIn, goToSignIn } = useSignInGate();
  const { profile: me } = useAuth();
  const [hot, setHot] = useState(false);
  const key = ['user', user.id];

  const patch = (on: boolean) =>
    queryClient.setQueryData<Profile>(key, (p) =>
      p ? { ...p, followedByMe: on, followerCount: Math.max(0, p.followerCount + (on ? 1 : -1)) } : p,
    );

  const toggle = useMutation({
    mutationFn: (on: boolean) => (on ? follow(user.id) : unfollow(user.id)),
    onMutate: async (on) => {
      await queryClient.cancelQueries({ queryKey: key }); // an in-flight refetch must not overwrite the optimistic value
      patch(on);
    },
    onError: (e, on) => {
      patch(!on);
      toast.error(
        e instanceof ApiError && e.code === 'follow_limit' ? LIMIT : "Couldn't update your follow. Please try again.",
      );
    },
    // The feed's Follow buttons and its Following tab catch up too.
    onSuccess: (_d, on) => onFollowChanged(queryClient, me?.id, user.id, on),
    onSettled: () => {
      // Reconcile with the server (an idempotent PUT may not have changed the count) and refresh my own "following" count.
      void queryClient.invalidateQueries({ queryKey: key });
      void queryClient.invalidateQueries({ queryKey: ['user', me?.id] });
      void queryClient.invalidateQueries({ queryKey: ['following'] });
    },
  });

  const followed = user.followedByMe;
  const label = followed ? (hot ? 'Unfollow' : 'Following') : 'Follow';
  const focusVisible = (el: HTMLElement) => {
    try { return el.matches(':focus-visible'); } catch { return false; }
  };

  return (
    <button
      type="button"
      aria-disabled={toggle.isPending || undefined}
      onMouseEnter={() => setHot(true)}
      onMouseLeave={() => setHot(false)}
      onFocus={(e) => setHot(focusVisible(e.currentTarget))}
      onBlur={() => setHot(false)}
      onClick={() => {
        setHot(false);
        if (!signedIn) return goToSignIn();
        if (!toggle.isPending) toggle.mutate(!followed);
      }}
      className={`inline-flex min-h-11 min-w-28 items-center justify-center rounded-full px-5 text-[15px] font-semibold transition-colors aria-disabled:cursor-wait ${
        followed ? 'border border-field bg-surface text-ink hover:bg-tint' : 'bg-ink text-on-ink hover:bg-ink/90'
      }`}
    >
      {label}
    </button>
  );
}
