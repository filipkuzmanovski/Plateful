import { useEffect, useMemo, useRef } from 'react';
import { useInfiniteQuery, useQueryClient } from '@tanstack/react-query';
import { Bell } from 'lucide-react';
import { getNotifications, markNotificationsRead, notificationKeys, type Notification } from '@/api/notifications';
import { useAuth } from '@/auth/AuthProvider';
import { Button, EmptyState, Spinner } from '@/components/ui';
import NotificationItem from './NotificationItem';

/** "/notifications": newest first, 20 a page with Load more. Opening it marks everything read; rows keep their unread look until the page is left. */
export default function NotificationsPage() {
  const { profile } = useAuth();
  const queryClient = useQueryClient();

  const list = useInfiniteQuery({
    queryKey: notificationKeys.list,
    queryFn: ({ pageParam }) => getNotifications(pageParam),
    initialPageParam: 0,
    getNextPageParam: (last, all) => (last.hasMore ? all.length : undefined),
    enabled: !!profile,
    refetchOnMount: 'always',
    // Each visit starts clean (no rows or dots from an earlier visit), and nothing refetches mid-visit:
    // a refetch would come back read: true and drop the unread look before the page is left.
    gcTime: 0,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });

  // Offset paging: a row can repeat across pages when new notifications arrive.
  const items = useMemo(() => {
    const seen = new Set<string>();
    const out: Notification[] = [];
    for (const page of list.data?.pages ?? []) {
      for (const n of page.items) {
        if (!seen.has(n.id)) {
          seen.add(n.id);
          out.push(n);
        }
      }
    }
    return out;
  }, [list.data]);

  // Once per page visit (a ref survives StrictMode's double effect and refetches), with the server's own time string.
  const marked = useRef(false);
  // Only from data fetched during this visit, never from a cached earlier one.
  const fresh = list.isFetchedAfterMount && !list.isFetching;
  const upTo = fresh ? list.data?.pages[0]?.items[0]?.createdAt : undefined;
  useEffect(() => {
    if (!upTo || marked.current) return;
    marked.current = true;
    markNotificationsRead(upTo)
      .then(() => queryClient.setQueryData(notificationKeys.unread, 0))
      .catch(() => { marked.current = false; });
  }, [upTo, queryClient]);

  const now = useMemo(() => new Date(), [list.dataUpdatedAt]); // eslint-disable-line react-hooks/exhaustive-deps

  let body;
  if (list.isPending) body = <Spinner />;
  else if (list.isError && !list.data) {
    body = (
      <div className="flex flex-col items-start gap-3">
        <p className="text-[15px] text-danger">Couldn't load your notifications.</p>
        <Button type="button" onClick={() => void list.refetch()}>Retry</Button>
      </div>
    );
  } else if (items.length === 0 && !list.hasNextPage) {
    body = (
      <EmptyState icon={Bell}>
        Nothing yet. When people follow you or like, rate or comment on your posts and recipes, it shows up here.
      </EmptyState>
    );
  } else {
    body = (
      <>
        <ul className="divide-y divide-rule">
          {items.map((n) => <NotificationItem key={n.id} n={n} myId={profile?.id} now={now} />)}
        </ul>
        {list.isFetchNextPageError && <p role="alert" className="mt-4 text-[15px] text-danger">Couldn't load more.</p>}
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
      <h1 className="mb-6 font-serif text-4xl leading-tight font-medium tracking-[-0.015em] text-ink">Notifications</h1>
      {body}
    </div>
  );
}
