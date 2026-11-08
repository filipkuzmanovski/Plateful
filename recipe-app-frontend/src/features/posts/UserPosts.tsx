import { useState } from 'react';
import { Link } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Clapperboard } from 'lucide-react';
import { getUserPosts } from '@/api/posts';
import { Pagination } from '@/components/Pagination';
import { EmptyState, Spinner } from '@/components/ui';
import { PostGrid } from './PostGrid';

/** One person's posts, newest first. On the signed-in user's own profile, the empty state offers a first post. */
export function UserPosts({ userId, own = false }: { userId: string; own?: boolean }) {
  const [page, setPage] = useState(0);
  const posts = useQuery({ queryKey: ['userPosts', userId, page], queryFn: () => getUserPosts(userId, page) });

  if (posts.isPending) return <Spinner />;
  if (posts.isError) return <p className="text-[15px] text-danger">Couldn't load posts.</p>;
  if (posts.data.content.length === 0) {
    return (
      <EmptyState
        icon={Clapperboard}
        action={
          own && (
            <Link
              to="/posts/new"
              className="inline-flex min-h-11 items-center justify-center rounded-full bg-ink px-5 py-2 text-[15px] font-semibold whitespace-nowrap text-on-ink transition-colors duration-200 ease-out hover:bg-ink/90"
            >
              Post a video
            </Link>
          )
        }
      >
        No posts yet.
      </EmptyState>
    );
  }
  return (
    <>
      <PostGrid posts={posts.data.content} />
      <Pagination page={posts.data.page.number} totalPages={posts.data.page.totalPages} onPage={setPage} />
    </>
  );
}
