import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import { Play, Volume2, VolumeX } from 'lucide-react';
import type { Post } from '@/api/posts';
import { Avatar, PLACEHOLDER_NAME } from '@/features/profile/Avatar';
import { userLabel } from '@/features/profile/UserBadge';
import { FeedActions } from './FeedActions';
import { FeedFollowButton } from './FeedFollowButton';
import { FEED_INDEX_ATTR } from './useActivePost';

/** How long a post must play on screen before it counts as watched. */
const VIEW_AFTER_MS = 2000;

/**
 * One full-screen post. Only the active post's video plays; the next one fetches just its metadata so it can
 * start quickly; every other post is its poster image alone, so scrolling never downloads videos nobody watches.
 */
export function FeedItem({
  post,
  index,
  role,
  muted,
  onToggleMuted,
  onWatched,
  onOpenComments,
  keepFollow,
  onFollowTouched,
  onBlocked,
}: {
  post: Post;
  index: number;
  /** `active` is on screen; `next` is the one after it; the rest are `idle`. */
  role: 'active' | 'next' | 'idle';
  muted: boolean;
  onToggleMuted: () => void;
  /** Called once the post has played for 2 seconds on screen. Absent when nobody is signed in. */
  onWatched?: (postId: string) => void;
  onOpenComments: () => void;
  /** The viewer pressed this author's Follow button during the visit, so it stays (reading "Following"). */
  keepFollow: boolean;
  onFollowTouched: (authorId: string) => void;
  /** The viewer blocked this post's author. */
  onBlocked: () => void;
}) {
  const active = role === 'active';
  const videoRef = useRef<HTMLVideoElement | null>(null);
  // When the video leaves the page, release its source: a bare unmount can leave the download running until GC.
  // Deferred and checked against the DOM because StrictMode runs this cleanup on an element that stays mounted,
  // and React would never put the src back.
  const attachVideo = useCallback((el: HTMLVideoElement | null) => {
    videoRef.current = el;
    if (!el) return;
    return () => {
      queueMicrotask(() => {
        if (el.isConnected) return;
        el.pause();
        el.removeAttribute('src');
        el.load();
      });
    };
  }, []);
  const [playing, setPlaying] = useState(false);
  const [expanded, setExpanded] = useState(false);

  // The same <video> goes from `next` to `active` without remounting, so autoPlay alone would not start it.
  useEffect(() => {
    const video = videoRef.current;
    if (!video) return;
    if (active) void video.play()?.catch(() => {});
    else {
      video.pause();
      setPlaying(false);
    }
  }, [active]);

  useEffect(() => {
    if (!active || !playing || !onWatched) return;
    const timer = setTimeout(() => onWatched(post.id), VIEW_AFTER_MS);
    return () => clearTimeout(timer);
  }, [active, playing, onWatched, post.id]);

  const togglePlay = () => {
    const video = videoRef.current;
    if (!video) return;
    if (video.paused) void video.play()?.catch(() => {});
    else video.pause();
  };

  const authorLabel = userLabel({ username: post.authorUsername });
  const showFollow = !post.mine && (!post.authorFollowedByMe || keepFollow);

  return (
    <article
      {...{ [FEED_INDEX_ATTR]: index }}
      aria-label={`Video by ${authorLabel}`}
      className="flex h-full snap-start snap-always justify-center"
    >
      <div className="relative h-full w-full overflow-hidden md:aspect-[9/16] md:w-auto">
        {role === 'idle' ? (
          <img src={post.posterUrl} alt="" className="size-full object-cover" />
        ) : (
          <video
            ref={attachVideo}
            src={post.videoUrl}
            poster={post.posterUrl}
            preload={active ? 'auto' : 'metadata'}
            autoPlay={active}
            muted={muted}
            loop
            playsInline
            onPlaying={() => setPlaying(true)}
            onPause={() => setPlaying(false)}
            className="size-full object-cover"
          />
        )}

        {active && (
          <button
            type="button"
            aria-label={playing ? 'Pause video' : 'Play video'}
            onClick={togglePlay}
            className="absolute inset-0 flex items-center justify-center"
          >
            {!playing && (
              <Play aria-hidden="true" className="size-16 fill-on-stage text-on-stage opacity-80" strokeWidth={1.5} />
            )}
          </button>
        )}

        {active && (
          <button
            type="button"
            aria-label={muted ? 'Turn sound on' : 'Turn sound off'}
            onClick={onToggleMuted}
            className="absolute top-3 right-3 z-10 flex size-11 items-center justify-center rounded-full bg-stage/50 text-on-stage transition-colors hover:bg-stage/70"
          >
            {muted ? <VolumeX aria-hidden="true" className="size-5" /> : <Volume2 aria-hidden="true" className="size-5" />}
          </button>
        )}

        {post.hidden && (
          <p
            role="status"
            className="absolute inset-x-3 top-16 z-10 rounded-card bg-stage/80 px-4 py-3 text-center text-[15px] font-semibold text-on-stage"
          >
            Hidden while an admin looks at reports.
          </p>
        )}

        <FeedActions post={post} onOpenComments={onOpenComments} onBlocked={onBlocked} />

        <div className="pointer-events-none absolute inset-x-0 bottom-0 z-[5] bg-linear-to-t from-stage/85 to-transparent pt-16 pr-20 pb-5 pl-4 text-on-stage">
          <div className="pointer-events-auto">
            <div className="flex items-center gap-3">
              <Link
                to={`/users/${post.authorId}`}
                className="inline-flex min-w-0 items-center gap-2 text-[15px] font-semibold underline-offset-2 hover:underline"
              >
                <Avatar url={post.authorAvatarUrl} name={post.authorUsername ?? PLACEHOLDER_NAME} size="md" decorative />
                <span className="truncate">{authorLabel}</span>
              </Link>
              {showFollow && <FeedFollowButton post={post} onTouched={onFollowTouched} />}
            </div>
            {post.caption && (
              <button
                type="button"
                aria-expanded={expanded}
                onClick={() => setExpanded((v) => !v)}
                className={`mt-1 block w-full text-left text-[15px] leading-snug ${expanded ? '' : 'line-clamp-2'}`}
              >
                {post.caption}
              </button>
            )}
            {post.recipeId && (
              <Link
                to={`/recipes/${post.recipeId}`}
                className="mt-3 inline-flex min-h-11 items-center rounded-full bg-accent px-4 text-[15px] font-semibold text-on-accent transition-opacity hover:opacity-90"
              >
                View recipe
              </Link>
            )}
          </div>
        </div>
      </div>
    </article>
  );
}
