import { useState } from 'react';
import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { Ban } from 'lucide-react';
import { toast } from 'sonner';
import { getBlocked, unblock } from '@/api/follows';
import { useAuth } from '@/auth/AuthProvider';
import { Button, EmptyState, Spinner } from '@/components/ui';
import type { UserDisplay } from '@/lib/types';
import { Avatar, PLACEHOLDER_NAME } from './Avatar';
import { userLabel } from './UserBadge';

/** Accounts I blocked, 20 a page with Load more; Unblock removes the row at once. */
export function BlockedList() {
  const { profile } = useAuth();
  const queryClient = useQueryClient();
  const [removed, setRemoved] = useState<Set<string>>(new Set());

  const list = useInfiniteQuery({
    queryKey: ['blocked', profile?.id],
    queryFn: ({ pageParam }) => getBlocked(pageParam),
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

  const unblockOne = useMutation({
    mutationFn: (u: UserDisplay) => unblock(u.id),
    onMutate: (u) => setGone(u.id, true),
    onError: (_e, u) => {
      setGone(u.id, false);
      toast.error("Couldn't unblock. Please try again.");
    },
    onSettled: (_d, _e, u) => {
      for (const key of [['user', u.id], ['user', profile?.id], ['feed'], ['userPosts'], ['userRecipes']]) {
        void queryClient.invalidateQueries({ queryKey: key });
      }
    },
  });

  const users = (list.data?.pages ?? []).flatMap((p) => p.content).filter((u) => !removed.has(u.id));

  if (list.isPending) return <Spinner />;
  if (list.isError) return <p className="text-[15px] text-danger">Couldn't load blocked accounts.</p>;
  if (users.length === 0 && !list.hasNextPage) return <EmptyState icon={Ban}>You haven't blocked anyone.</EmptyState>;

  return (
    <>
      <ul className="divide-y divide-rule">
        {users.map((u) => (
          <li key={u.id} className="flex items-center gap-3 py-3">
            <Avatar url={u.avatarUrl} name={u.username ?? PLACEHOLDER_NAME} size="md" decorative />
            <span className="min-w-0 flex-1 truncate text-[15px] font-semibold text-ink">{userLabel(u)}</span>
            <Button type="button" variant="outline" aria-label={`Unblock ${userLabel(u)}`} onClick={() => unblockOne.mutate(u)}>
              Unblock
            </Button>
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
