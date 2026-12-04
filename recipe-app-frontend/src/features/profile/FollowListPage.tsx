import { useState } from 'react';
import { Link } from 'react-router';
import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { Users } from 'lucide-react';
import { toast } from 'sonner';
import { getFollowers, getFollowing, unfollow } from '@/api/follows';
import { useAuth } from '@/auth/AuthProvider';
import { Button, EmptyState, Spinner } from '@/components/ui';
import { onFollowChanged } from '@/features/feed/useFeed';
import type { UserDisplay } from '@/lib/types';
import { Avatar, PLACEHOLDER_NAME } from './Avatar';
import { userLabel } from './UserBadge';

/** "/me/followers" (who follows me) or "/me/following" (who I follow, each with Unfollow), 20 a page with Load more. */
export default function FollowListPage({ kind }: { kind: 'followers' | 'following' }) {
  const { profile } = useAuth();
  const queryClient = useQueryClient();
  const isFollowing = kind === 'following';
  // Rows the user unfollowed here leave the list at once; the list is not refetched, so paging stays put.
  const [removed, setRemoved] = useState<Set<string>>(new Set());

  const list = useInfiniteQuery({
    queryKey: [kind, profile?.id],
    queryFn: ({ pageParam }) => (isFollowing ? getFollowing(pageParam) : getFollowers(pageParam)),
    initialPageParam: 0,
    getNextPageParam: (last) => (last.page.number + 1 < last.page.totalPages ? last.page.number + 1 : undefined),
    enabled: !!profile,
    refetchOnMount: 'always',
  });

  const setGone = (id: string, gone: boolean) =>
    setRemoved((s) => {
      const next = new Set(s);
      if (gone) next.add(id); else next.delete(id);
      return next;
    });

  const unfollowOne = useMutation({
    mutationFn: (u: UserDisplay) => unfollow(u.id),
    onMutate: (u) => setGone(u.id, true),
    onError: (_e, u) => {
      setGone(u.id, false);
      toast.error("Couldn't unfollow. Please try again.");
    },
    onSuccess: (_d, u) => onFollowChanged(queryClient, profile?.id, u.id, false),
    onSettled: (_d, _e, u) => {
      void queryClient.invalidateQueries({ queryKey: ['user', profile?.id] });
      void queryClient.invalidateQueries({ queryKey: ['user', u.id] });
    },
  });

  const users = (list.data?.pages ?? []).flatMap((p) => p.content).filter((u) => !removed.has(u.id));
  const title = isFollowing ? 'Following' : 'Followers';

  let body;
  if (list.isPending) body = <Spinner />;
  else if (list.isError) body = <p className="text-[15px] text-danger">Couldn't load this list.</p>;
  else if (users.length === 0 && !list.hasNextPage) {
    body = <EmptyState icon={Users}>{isFollowing ? "You're not following anyone yet." : 'No followers yet.'}</EmptyState>;
  } else {
    body = (
      <>
        <ul className="divide-y divide-rule">
          {users.map((u) => (
            <li key={u.id} className="flex items-center gap-3 py-3">
              <Link to={`/users/${u.id}`} className="flex min-w-0 flex-1 items-center gap-3 hover:underline">
                <Avatar url={u.avatarUrl} name={u.username ?? PLACEHOLDER_NAME} size="md" decorative />
                <span className="truncate text-[15px] font-semibold text-ink">{userLabel(u)}</span>
              </Link>
              {isFollowing && (
                <Button
                  type="button"
                  variant="outline"
                  aria-label={`Unfollow ${userLabel(u)}`}
                  onClick={() => unfollowOne.mutate(u)}
                >
                  Unfollow
                </Button>
              )}
            </li>
          ))}
        </ul>
        {list.hasNextPage && (
          <div className="mt-6 flex justify-center">
            <Button type="button" variant="outline" disabled={list.isFetchingNextPage} onClick={() => void list.fetchNextPage()}>
              Load more
            </Button>
          </div>
        )}
      </>
    );
  }

  return (
    <div className="max-w-2xl">
      <p>
        <Link to="/me" className="text-[15px] text-ink underline decoration-rule underline-offset-4 hover:decoration-ink">
          Back to your profile
        </Link>
      </p>
      <h1 className="mt-3 mb-6 font-serif text-4xl leading-tight font-medium tracking-[-0.015em] text-ink">{title}</h1>
      {body}
    </div>
  );
}
