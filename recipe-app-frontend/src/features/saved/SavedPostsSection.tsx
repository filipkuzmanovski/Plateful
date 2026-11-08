import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { getSavedPosts } from '@/api/posts';
import { PostGrid } from '@/features/posts/PostGrid';
import { Pagination } from '@/components/Pagination';
import { Spinner } from '@/components/ui';
import { useAuth } from '@/auth/AuthProvider';

/** The signed-in user's saved posts, newest saved first. Unsaving a post refetches this list via ['savedPosts']. */
export function SavedPostsSection() {
  const { profile } = useAuth();
  const [page, setPage] = useState(0);
  const saved = useQuery({
    queryKey: ['savedPosts', profile?.id, page],
    queryFn: () => getSavedPosts(page),
    enabled: !!profile,
  });

  // Unsaving the last post of a later page leaves it empty: step back.
  const emptyLaterPage = !!saved.data && saved.data.content.length === 0 && page > 0;
  const lastPage = saved.data ? Math.max(0, saved.data.page.totalPages - 1) : 0;
  useEffect(() => {
    if (emptyLaterPage) setPage(Math.min(page - 1, lastPage));
  }, [emptyLaterPage, page, lastPage]);

  if (saved.isPending || emptyLaterPage) return <Spinner />;
  if (saved.isError) return <p className="text-[15px] text-danger">Couldn't load saved posts.</p>;
  if (saved.data.content.length === 0) {
    return (
      <p className="rounded-card border border-dashed border-rule px-4 py-10 text-center text-[15px] text-ink-soft">
        No saved posts yet.
      </p>
    );
  }
  return (
    <>
      <PostGrid posts={saved.data.content} />
      <Pagination page={saved.data.page.number} totalPages={saved.data.page.totalPages} onPage={setPage} />
    </>
  );
}
