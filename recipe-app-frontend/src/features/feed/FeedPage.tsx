import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { recordView, type Post } from '@/api/posts';
import { getUser } from '@/api/users';
import { useAuth } from '@/auth/AuthProvider';
import { FeedComments } from './FeedComments';
import { FeedItem } from './FeedItem';
import { FEED_INDEX_ATTR, useActivePost } from './useActivePost';
import { removeAuthorFromFeed, useFeed, type FeedTab } from './useFeed';

/** Start fetching the next page when this few posts are left. */
const PREFETCH_WITHIN = 3;

const pillLink =
  'inline-flex min-h-11 items-center rounded-full bg-accent px-5 text-[15px] font-semibold text-on-accent transition-opacity hover:opacity-90';

function RetryButton({ onClick }: { onClick: () => void }) {
  return (
    <button type="button" onClick={onClick} className={pillLink}>
      Retry
    </button>
  );
}

function Message({ children, action }: { children: ReactNode; action?: ReactNode }) {
  return (
    <div className="flex h-full snap-start flex-col items-center justify-center gap-4 px-6 text-center text-on-stage">
      <p className="max-w-sm font-serif text-[24px] leading-snug">{children}</p>
      {action}
    </div>
  );
}

/** "For you" and "Following" over the video; signed in only. The tab lives in the URL so back and refresh keep it. */
function FeedTabs({ tab }: { tab: FeedTab }) {
  const tabLink = (to: string, label: string, current: boolean) => (
    <Link
      to={to}
      aria-current={current ? 'page' : undefined}
      className={`inline-flex min-h-11 items-center rounded-full px-4 text-[15px] font-semibold transition-colors ${
        current ? 'bg-on-stage text-stage' : 'text-on-stage hover:bg-stage/60'
      }`}
    >
      {label}
    </Link>
  );
  return (
    <nav
      aria-label="Feed"
      className="absolute top-3 left-1/2 z-10 flex -translate-x-1/2 gap-1 rounded-full bg-stage/50 p-1"
    >
      {tabLink('/feed', 'For you', tab === 'for-you')}
      {tabLink('/feed?tab=following', 'Following', tab === 'following')}
    </nav>
  );
}

/** An empty Following tab: nobody followed yet, or the people followed have nothing to show. */
function EmptyFollowing() {
  const { profile } = useAuth();
  const counts = useQuery({
    queryKey: ['user', profile?.id],
    queryFn: () => getUser(profile!.id),
    enabled: !!profile,
  });
  if (counts.isPending) return <Message><span role="status">Loading…</span></Message>;
  if ((counts.data?.followingCount ?? 0) > 0) return <Message>You're all caught up.</Message>;
  return (
    <Message action={<Link to="/feed" className={pillLink}>Go to For you</Link>}>
      Follow cooks to see their posts here.
    </Message>
  );
}

interface StageProps {
  tab: FeedTab;
  startPostId: string | undefined;
  /** From ?comment= on /posts/:id: the start post's comments open on it. */
  focusCommentId: string | null;
  signedIn: boolean;
  muted: boolean;
  onToggleMuted: () => void;
  followTouched: ReadonlySet<string>;
  onFollowTouched: (authorId: string) => void;
}

/** One tab's list. Keyed by the tab, so a switch starts at the top with that tab's own list. */
function FeedStage({ tab, startPostId, focusCommentId, signedIn, muted, onToggleMuted, followTouched, onFollowTouched }: StageProps) {
  const queryClient = useQueryClient();
  const feed = useFeed(startPostId, tab);
  const scroller = useRef<HTMLDivElement>(null);
  const [commentsFor, setCommentsFor] = useState<string | null>(() => (startPostId && focusCommentId ? startPostId : null));

  const posts = useMemo(() => feed.data?.pages.flatMap((page) => page.items) ?? [], [feed.data]);
  const active = useActivePost(scroller, posts.length);
  const unavailable = feed.data?.pages[0]?.unavailable ?? false;

  const { hasNextPage, isFetchingNextPage, isFetchNextPageError, fetchNextPage } = feed;
  // Near the end, or with nothing loaded left (a block can take every loaded post out) while more pages remain.
  // Not again after a failed page: "Couldn't load more" and a Retry button show instead of a retry loop.
  useEffect(() => {
    if (hasNextPage && !isFetchingNextPage && !isFetchNextPageError && active >= posts.length - PREFETCH_WITHIN) {
      void fetchNextPage();
    }
  }, [active, posts.length, hasNextPage, isFetchingNextPage, isFetchNextPageError, fetchNextPage]);

  // Once per post per visit; views need a signed-in user.
  const watched = useRef(new Set<string>());
  const onWatched = useCallback((postId: string) => {
    if (watched.current.has(postId)) return;
    watched.current.add(postId);
    recordView(postId).catch(() => {});
  }, []);

  // After a block the person's posts leave the list in place. Any of theirs above the blocked post would shift
  // the rest up, so put the viewer on the post that came after it.
  const landOn = useRef<number | null>(null);
  const onBlocked = (blocked: Post) => {
    const index = posts.findIndex((p) => p.id === blocked.id);
    if (index >= 0) {
      landOn.current = index - posts.slice(0, index).filter((p) => p.authorId === blocked.authorId).length;
    }
    removeAuthorFromFeed(queryClient, blocked.authorId);
  };
  useLayoutEffect(() => {
    const target = landOn.current;
    if (target === null) return;
    landOn.current = null;
    scroller.current?.querySelector(`[${FEED_INDEX_ATTR}="${target}"]`)?.scrollIntoView({ block: 'start', behavior: 'instant' });
  }, [posts]);

  // Arrow keys move one post, unless something else (a field, the comments) is using them.
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.key !== 'ArrowDown' && e.key !== 'ArrowUp') || commentsFor) return;
      if (e.target instanceof Element && e.target.closest('input, textarea, select, [role="dialog"], [role="menu"]')) return;
      const next = active + (e.key === 'ArrowDown' ? 1 : -1);
      scroller.current
        ?.querySelector(`[${FEED_INDEX_ATTR}="${next}"]`)
        ?.scrollIntoView({ behavior: 'smooth' });
      e.preventDefault();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [active, commentsFor]);

  const commentsPost = posts.find((p) => p.id === commentsFor) ?? null;

  const retryNextPage = () => void fetchNextPage();

  let body: ReactNode;
  if (feed.isError && !feed.data) {
    body = <Message action={<RetryButton onClick={() => void feed.refetch()} />}>Couldn't load the feed.</Message>;
  } else if (posts.length === 0 && hasNextPage && isFetchNextPageError && !isFetchingNextPage) {
    body = <Message action={<RetryButton onClick={retryNextPage} />}>Couldn't load the feed.</Message>;
  } else if (feed.isPending || (posts.length === 0 && hasNextPage)) {
    // Empty with more pages to come (e.g. a block emptied what was loaded): the effect above is fetching the next.
    body = <Message><span role="status">Loading…</span></Message>;
  } else if (posts.length === 0 && tab === 'following') {
    body = <EmptyFollowing />;
  } else if (posts.length === 0) {
    body = (
      <Message action={signedIn && <Link to="/posts/new" className={pillLink}>Post</Link>}>
        No posts yet. Be the first.
      </Message>
    );
  } else {
    body = (
      <>
        {posts.map((post, i) => (
          <FeedItem
            key={post.id}
            post={post}
            index={i}
            role={i === active ? 'active' : i === active + 1 ? 'next' : 'idle'}
            muted={muted}
            onToggleMuted={onToggleMuted}
            onWatched={signedIn ? onWatched : undefined}
            onOpenComments={() => setCommentsFor(post.id)}
            keepFollow={followTouched.has(post.authorId)}
            onFollowTouched={onFollowTouched}
            onBlocked={() => onBlocked(post)}
          />
        ))}
        {hasNextPage && isFetchingNextPage && isFetchNextPageError && (
          <Message><span role="status">Loading…</span></Message>
        )}
        {hasNextPage && !isFetchingNextPage && isFetchNextPageError && (
          <Message action={<RetryButton onClick={retryNextPage} />}>
            <span role="alert">Couldn't load more.</span>
          </Message>
        )}
        {!hasNextPage && <Message>You're all caught up.</Message>}
      </>
    );
  }

  return (
    <>
      {unavailable && (
        <p
          role="status"
          className="absolute top-3 left-1/2 z-10 -translate-x-1/2 rounded-full bg-stage/80 px-4 py-2 text-[15px] font-semibold whitespace-nowrap text-on-stage"
        >
          This post is no longer available.
        </p>
      )}
      <div ref={scroller} className="h-full snap-y snap-mandatory overflow-y-auto overscroll-contain">
        {body}
      </div>
      {commentsPost && (
        <FeedComments
          post={commentsPost}
          onClose={() => setCommentsFor(null)}
          focusCommentId={commentsPost.id === startPostId ? focusCommentId : null}
        />
      )}
    </>
  );
}

/**
 * The video feed at /feed, and at /posts/:id with that post first. One post per screen; the stage fills the
 * space under the header, and on wide screens the video sits in a centred 9:16 column. Signed in, /feed has the
 * "For you" and "Following" tabs (`?tab=following`); signed out, or on /posts/:id, it is the For you feed alone.
 */
export default function FeedPage() {
  const { id: startPostId } = useParams<{ id: string }>();
  const [params] = useSearchParams();
  const { status } = useAuth();
  const signedIn = status === 'ready';
  const showTabs = signedIn && !startPostId;
  const tab: FeedTab = showTabs && params.get('tab') === 'following' ? 'following' : 'for-you';

  // Both last for the visit, across tabs: the sound choice, and the authors whose Follow button was pressed.
  const [muted, setMuted] = useState(true);
  const [followTouched, setFollowTouched] = useState<ReadonlySet<string>>(() => new Set());
  const onToggleMuted = useCallback(() => setMuted((m) => !m), []);
  const onFollowTouched = useCallback(
    (authorId: string) => setFollowTouched((s) => (s.has(authorId) ? s : new Set(s).add(authorId))),
    [],
  );

  return (
    <div className="fixed inset-x-0 top-16 bottom-0 z-20 bg-stage">
      {showTabs && <FeedTabs tab={tab} />}
      <FeedStage
        key={tab}
        tab={tab}
        startPostId={startPostId}
        focusCommentId={startPostId ? params.get('comment') : null}
        signedIn={signedIn}
        muted={muted}
        onToggleMuted={onToggleMuted}
        followTouched={followTouched}
        onFollowTouched={onFollowTouched}
      />
    </div>
  );
}
