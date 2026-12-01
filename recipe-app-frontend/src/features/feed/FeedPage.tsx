import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Link, useParams } from 'react-router';
import { recordView } from '@/api/posts';
import { useAuth } from '@/auth/AuthProvider';
import { FeedComments } from './FeedComments';
import { FeedItem } from './FeedItem';
import { FEED_INDEX_ATTR, useActivePost } from './useActivePost';
import { useFeed } from './useFeed';

/** Start fetching the next page when this few posts are left. */
const PREFETCH_WITHIN = 3;

function Message({ children, action }: { children: ReactNode; action?: ReactNode }) {
  return (
    <div className="flex h-full snap-start flex-col items-center justify-center gap-4 px-6 text-center text-on-stage">
      <p className="max-w-sm font-serif text-[24px] leading-snug">{children}</p>
      {action}
    </div>
  );
}

/**
 * The video feed at /feed, and at /posts/:id with that post first. One post per screen; the stage fills the
 * space under the header, and on wide screens the video sits in a centred 9:16 column.
 */
export default function FeedPage() {
  const { id: startPostId } = useParams<{ id: string }>();
  const { status } = useAuth();
  const feed = useFeed(startPostId);
  const scroller = useRef<HTMLDivElement>(null);
  const [muted, setMuted] = useState(true); // for the rest of the visit: it lives here, not per post
  const [commentsFor, setCommentsFor] = useState<string | null>(null);

  const posts = useMemo(() => feed.data?.pages.flatMap((page) => page.items) ?? [], [feed.data]);
  const active = useActivePost(scroller, posts.length);
  const unavailable = feed.data?.pages[0]?.unavailable ?? false;

  const { hasNextPage, isFetchingNextPage, fetchNextPage } = feed;
  useEffect(() => {
    if (hasNextPage && !isFetchingNextPage && posts.length > 0 && active >= posts.length - PREFETCH_WITHIN) {
      void fetchNextPage();
    }
  }, [active, posts.length, hasNextPage, isFetchingNextPage, fetchNextPage]);

  // Once per post per visit; views need a signed-in user.
  const watched = useRef(new Set<string>());
  const signedIn = status === 'ready';
  const onWatched = useCallback((postId: string) => {
    if (watched.current.has(postId)) return;
    watched.current.add(postId);
    recordView(postId).catch(() => {});
  }, []);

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

  let body: ReactNode;
  if (feed.isError) {
    body = <Message>Couldn't load the feed.</Message>;
  } else if (feed.isPending) {
    body = <Message><span role="status">Loading…</span></Message>;
  } else if (posts.length === 0) {
    body = (
      <Message
        action={
          signedIn && (
            <Link
              to="/posts/new"
              className="inline-flex min-h-11 items-center rounded-full bg-accent px-5 text-[15px] font-semibold text-on-accent transition-opacity hover:opacity-90"
            >
              Post
            </Link>
          )
        }
      >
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
            onToggleMuted={() => setMuted((m) => !m)}
            onWatched={signedIn ? onWatched : undefined}
            onOpenComments={() => setCommentsFor(post.id)}
          />
        ))}
        {!hasNextPage && <Message>You're all caught up.</Message>}
      </>
    );
  }

  return (
    <div className="fixed inset-x-0 top-16 bottom-0 z-20 bg-stage">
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
      {commentsPost && <FeedComments post={commentsPost} onClose={() => setCommentsFor(null)} />}
    </div>
  );
}
