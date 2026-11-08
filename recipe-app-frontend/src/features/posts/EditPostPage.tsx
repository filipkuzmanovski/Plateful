import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CircleAlert, LockKeyhole } from 'lucide-react';
import { ApiError } from '@/api/client';
import { getPost, updatePost } from '@/api/posts';
import { Button, EmptyState, Spinner } from '@/components/ui';
import { CaptionField } from './CaptionField';
import { RecipeLinkPicker, type LinkedRecipe } from './RecipeLinkPicker';

export default function EditPostPage() {
  const { id = '' } = useParams<{ id: string }>();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const post = useQuery({ queryKey: ['post', id], queryFn: () => getPost(id) });

  const [caption, setCaption] = useState('');
  const [recipe, setRecipe] = useState<LinkedRecipe | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [hydratedFor, setHydratedFor] = useState<string | null>(null);
  const data = post.data;
  useEffect(() => {
    if (data && hydratedFor !== data.id) {
      setHydratedFor(data.id);
      setCaption(data.caption ?? '');
      setRecipe(data.recipeId && data.recipeTitle ? { id: data.recipeId, title: data.recipeTitle } : null);
    }
  }, [data, hydratedFor]);

  const save = useMutation({
    mutationFn: () => updatePost(id, { caption: caption.trim() === '' ? null : caption.trim(), recipeId: recipe?.id ?? null }),
    onSuccess: (saved) => {
      queryClient.setQueryData(['post', saved.id], saved);
      void queryClient.invalidateQueries({ queryKey: ['feed'] });
      void queryClient.invalidateQueries({ queryKey: ['userPosts'] });
      void queryClient.invalidateQueries({ queryKey: ['savedPosts'] });
      navigate(`/posts/${saved.id}`);
    },
    onError: (e) => setError(e instanceof ApiError ? e.detail : 'Something went wrong'),
  });

  if (post.isPending) return <Spinner />;
  if (post.isError || !data) return <EmptyState icon={CircleAlert}>Couldn't load this post for editing.</EmptyState>;
  if (!data.mine) return <EmptyState icon={LockKeyhole}>You can only edit your own posts.</EmptyState>;

  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        setError(null);
        save.mutate();
      }}
      className="mx-auto max-w-xl"
    >
      <header className="mb-8">
        <h1 className="font-serif text-4xl leading-[1.05] font-medium tracking-[-0.015em] text-ink sm:text-5xl">
          Edit post
        </h1>
        <p className="mt-2 text-[15px] text-ink-soft">The video stays as it is. You can change the caption and the recipe.</p>
      </header>

      <div className="space-y-6 rounded-card border border-rule bg-surface p-5 sm:p-7">
        <video
          controls
          playsInline
          preload="metadata"
          aria-label="Post video"
          src={data.videoUrl}
          poster={data.posterUrl}
          className="mx-auto max-h-[60vh] rounded-md bg-tint"
        />
        <CaptionField value={caption} onChange={setCaption} />
        <RecipeLinkPicker value={recipe} onChange={setRecipe} />
      </div>

      {error && (
        <p role="alert" className="mt-4 text-[14px] font-medium text-danger">
          {error}
        </p>
      )}

      <div className="mt-8 flex justify-end">
        <Button type="submit" disabled={save.isPending}>
          Save post
        </Button>
      </div>
    </form>
  );
}
