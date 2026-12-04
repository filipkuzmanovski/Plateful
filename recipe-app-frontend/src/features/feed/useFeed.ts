import { useInfiniteQuery, type InfiniteData, type QueryClient } from '@tanstack/react-query';
import { ApiError } from '@/api/client';
import { getFeed, getPost, type FeedPage, type Post } from '@/api/posts';
import { useAuth } from '@/auth/AuthProvider';

/** One page of the feed. `unavailable` is set on the first page when the post the visit started at is gone or hidden. */
export interface FeedResultPage extends FeedPage { unavailable: boolean }

interface Cursor { cursor: string; session: string }

/** `null` when the post is missing or hidden from this reader; any other failure is a real error. */
async function loadStartPost(id: string): Promise<Post | null> {
  try {
    return await getPost(id);
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) return null;
    throw e;
  }
}

/** "For you" is everyone's posts; "Following" only those of people the viewer follows (signed in only). */
export type FeedTab = 'for-you' | 'following';

/**
 * The feed as an infinite list. The first page is fetched without a session; every later page sends back the
 * session the first page returned, so posts created or watched during the visit neither move nor repeat. With
 * `startPostId` that post goes first and is dropped from the pages after it. Nothing refetches on its own: a
 * refetch mid-visit would swap the post under the viewer's thumb. The tab is part of the key, so the two lists
 * never mix.
 */
export function useFeed(startPostId?: string, tab: FeedTab = 'for-you') {
  const { status, profile } = useAuth();
  const following = tab === 'following';
  return useInfiniteQuery({
    queryKey: ['feed', profile?.id ?? null, tab, startPostId ?? null],
    enabled: status !== 'loading',
    initialPageParam: null as Cursor | null,
    queryFn: async ({ pageParam }): Promise<FeedResultPage> => {
      if (pageParam) {
        const page = await getFeed(pageParam.session, pageParam.cursor, following);
        return { ...page, items: page.items.filter((p) => p.id !== startPostId), unavailable: false };
      }
      const [page, start] = await Promise.all([
        getFeed(null, null, following),
        startPostId ? loadStartPost(startPostId) : null,
      ]);
      const rest = page.items.filter((p) => p.id !== startPostId);
      return { ...page, items: start ? [start, ...rest] : rest, unavailable: !!startPostId && !start };
    },
    // The session is the first page's: it is the one the visit is pinned to.
    getNextPageParam: (last, all) => (last.nextCursor ? { cursor: last.nextCursor, session: all[0].session } : undefined),
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });
}

/**
 * Rewrites the items of every cached feed list (both tabs, every start post). A cache write clears TanStack's
 * "invalidated" mark, and the feed never goes stale on its own (staleTime Infinity), so a list that was marked to
 * load fresh next time (e.g. the Following tab after a Follow) is marked again; nothing is refetched now.
 */
function updateFeeds(queryClient: QueryClient, items: (items: Post[]) => Post[]) {
  const marked = queryClient
    .getQueryCache()
    .findAll({ queryKey: ['feed'] })
    .filter((q) => q.state.isInvalidated)
    .map((q) => q.queryKey);
  queryClient.setQueriesData<InfiniteData<FeedResultPage>>({ queryKey: ['feed'] }, (data) =>
    data && { ...data, pages: data.pages.map((page) => ({ ...page, items: items(page.items) })) },
  );
  for (const queryKey of marked) {
    void queryClient.invalidateQueries({ queryKey, exact: true, refetchType: 'none' });
  }
}

/** Changes one post wherever the feed (and the single-post cache) holds it, without refetching. */
export function patchPost(queryClient: QueryClient, id: string, change: (post: Post) => Post) {
  updateFeeds(queryClient, (items) => items.map((p) => (p.id === id ? change(p) : p)));
  queryClient.setQueryData<Post>(['post', id], (post) => post && change(post));
}

/** Takes a post out of the feed, e.g. after its author deleted it. */
export function removePostFromFeed(queryClient: QueryClient, id: string) {
  updateFeeds(queryClient, (items) => items.filter((p) => p.id !== id));
  queryClient.removeQueries({ queryKey: ['post', id] });
}

/** Changes every loaded post by one author, in both tabs, without refetching (e.g. after following them). */
export function patchAuthor(queryClient: QueryClient, authorId: string, change: (post: Post) => Post) {
  updateFeeds(queryClient, (items) => items.map((p) => (p.authorId === authorId ? change(p) : p)));
}

/**
 * After the viewer followed or unfollowed someone, from any Follow control (the feed's, a profile's, the
 * Following list's): every loaded post by them shows the new state, and the Following tab is marked to load fresh
 * next time it is opened. Not now: a refetch would move the list under the viewer. The patch keeps that mark.
 */
export function onFollowChanged(queryClient: QueryClient, meId: string | null | undefined, authorId: string, on: boolean) {
  patchAuthor(queryClient, authorId, (p) => ({ ...p, authorFollowedByMe: on }));
  void queryClient.invalidateQueries({ queryKey: ['feed', meId ?? null, 'following'], refetchType: 'none' });
}

/**
 * Takes every loaded post by one author out of both tabs, after blocking them. The list is filtered where it is
 * rather than refetched, so the viewer stays in place; later pages come from the server without them.
 */
export function removeAuthorFromFeed(queryClient: QueryClient, authorId: string) {
  updateFeeds(queryClient, (items) => items.filter((p) => p.authorId !== authorId));
}
