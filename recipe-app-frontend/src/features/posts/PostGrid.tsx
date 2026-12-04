import { Link } from 'react-router';
import { Play } from 'lucide-react';
import type { Post } from '@/api/posts';
import { formatClock } from '@/lib/formatClock';
import { userLabel } from '@/features/profile/UserBadge';

/** Poster thumbnails for a list of posts: the length as m:ss bottom right, a Hidden badge top left, each opening the post. */
export function PostGrid({ posts }: { posts: Post[] }) {
  return (
    <ul className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4">
      {posts.map((post) => (
        <li key={post.id}>
          <Link
            to={`/posts/${post.id}`}
            aria-label={post.caption ? `Post: ${post.caption}` : `Post by ${userLabel({ username: post.authorUsername })}`}
            className="group relative block aspect-[9/16] overflow-hidden rounded-md bg-tint"
          >
            <img
              src={post.posterUrl}
              alt=""
              loading="lazy"
              className="size-full object-cover transition-[filter] duration-200 group-hover:brightness-95 group-focus-visible:brightness-95"
            />
            {post.hidden && (
              <span className="absolute top-2 left-2 rounded-full bg-danger px-2.5 py-0.5 text-[12px] font-semibold text-on-danger">
                Hidden
              </span>
            )}
            <span className="absolute right-2 bottom-2 inline-flex items-center gap-1 rounded-full bg-ink/85 px-2.5 py-1 text-[13px] font-semibold text-on-ink">
              <Play aria-hidden="true" className="size-3 fill-current" strokeWidth={2} />
              {formatClock(post.durationSeconds)}
            </span>
          </Link>
        </li>
      ))}
    </ul>
  );
}
