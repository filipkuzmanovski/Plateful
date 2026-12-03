import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { ApiError } from '@/api/client';
import { follow, unfollow } from '@/api/follows';
import type { Post } from '@/api/posts';
import { useAuth } from '@/auth/AuthProvider';
import { useSignInGate } from '@/auth/useSignInGate';
import { patchAuthor } from './useFeed';

const LIMIT = "You're following a lot of people today. Try again tomorrow.";

/**
 * The small Follow button next to a post's author. Following flips every loaded post by that author at once
 * (rolled back on error) and reads "Following" for the rest of the visit; `onTouched` tells the page to keep the
 * button showing until then. On the next load the server says the viewer follows them, and the button is gone.
 * Signed out it sends the visitor to sign-in, like the profile's Follow button.
 */
export function FeedFollowButton({ post, onTouched }: { post: Post; onTouched: (authorId: string) => void }) {
  const queryClient = useQueryClient();
  const { signedIn, goToSignIn } = useSignInGate();
  const { profile: me } = useAuth();
  const authorId = post.authorId;
  const followed = post.authorFollowedByMe;

  const set = (on: boolean) => patchAuthor(queryClient, authorId, (p) => ({ ...p, authorFollowedByMe: on }));

  const toggle = useMutation({
    mutationFn: (on: boolean) => (on ? follow(authorId) : unfollow(authorId)),
    onMutate: (on) => {
      onTouched(authorId);
      set(on);
    },
    onError: (e, on) => {
      set(!on);
      toast.error(
        e instanceof ApiError && e.code === 'follow_limit' ? LIMIT : "Couldn't update your follow. Please try again.",
      );
    },
    onSettled: () => {
      void queryClient.invalidateQueries({ queryKey: ['user', authorId] });
      void queryClient.invalidateQueries({ queryKey: ['user', me?.id] });
      void queryClient.invalidateQueries({ queryKey: ['following'] });
      // The Following tab gains or loses this cook on its next load; refetching it now would move the list under the viewer.
      void queryClient.invalidateQueries({ queryKey: ['feed', me?.id ?? null, 'following'], refetchType: 'none' });
    },
  });

  return (
    <button
      type="button"
      aria-disabled={toggle.isPending || undefined}
      onClick={() => {
        if (!signedIn) return goToSignIn();
        if (!toggle.isPending) toggle.mutate(!followed);
      }}
      className={`inline-flex min-h-11 items-center rounded-full px-4 text-[13px] font-semibold transition-colors aria-disabled:cursor-wait ${
        followed ? 'border border-on-stage/60 bg-stage/40 text-on-stage hover:bg-stage/60' : 'bg-on-stage text-stage hover:bg-on-stage/90'
      }`}
    >
      {followed ? 'Following' : 'Follow'}
    </button>
  );
}
