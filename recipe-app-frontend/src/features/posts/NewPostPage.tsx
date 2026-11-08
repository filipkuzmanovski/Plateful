import { useState } from 'react';
import { useNavigate } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '@/api/client';
import { canPost, createPost, type CanPostReason } from '@/api/posts';
import { deleteVideoFiles } from '@/api/videos';
import { useAuth } from '@/auth/AuthProvider';
import { Button } from '@/components/ui';
import { CaptionField } from './CaptionField';
import { PostVideoField } from './PostVideoField';
import { RecipeLinkPicker, type LinkedRecipe } from './RecipeLinkPicker';
import type { RecipeVideoInput } from '@/lib/types';

const BLOCKED_MESSAGES: Record<CanPostReason, string> = {
  storage_full: 'Posting is paused while we free up space.',
  post_limit: "You've posted 5 times today. You can post again tomorrow.",
};

const isBlockCode = (code: string | undefined): code is CanPostReason => code === 'storage_full' || code === 'post_limit';

/** True when the server rejected the post because of the daily limit, full storage or the video itself. */
const refusedVideo = (e: unknown) =>
  e instanceof ApiError && (e.status === 429 || e.status === 507 || (e.status === 400 && !!e.errors?.video));

export default function NewPostPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { profile } = useAuth();
  const [video, setVideo] = useState<RecipeVideoInput | null>(null);
  const [videoBusy, setVideoBusy] = useState(false);
  const [caption, setCaption] = useState('');
  const [recipe, setRecipe] = useState<LinkedRecipe | null>(null);
  const [error, setError] = useState<string | null>(null);

  // A failed check must not lock people out: the server enforces both limits on create anyway.
  const allowance = useQuery({ queryKey: ['canPost'], queryFn: canPost, staleTime: 0, retry: false });
  const blockedReason = allowance.data && !allowance.data.allowed ? allowance.data.reason : null;
  const pickerDisabled = allowance.isPending || (allowance.data ? !allowance.data.allowed : false);

  const create = useMutation({
    mutationFn: createPost,
    onSuccess: (post) => {
      queryClient.setQueryData(['post', post.id], post);
      void queryClient.invalidateQueries({ queryKey: ['feed'] });
      void queryClient.invalidateQueries({ queryKey: ['userPosts'] });
      void queryClient.invalidateQueries({ queryKey: ['canPost'] });
      navigate(`/posts/${post.id}`);
    },
    onError: (e, variables) => {
      // Delete the uploaded files only when the server definitively refused them (limits or the video itself).
      // Otherwise keep them: the person can fix a field and post again, and a broken live post is worse than an orphan.
      if (refusedVideo(e)) {
        void deleteVideoFiles([variables.video.path, variables.video.posterPath]);
        setVideo(null);
      }
      if (e instanceof ApiError && isBlockCode(e.code)) {
        setError(BLOCKED_MESSAGES[e.code]);
        void queryClient.invalidateQueries({ queryKey: ['canPost'] });
      } else {
        setError(e instanceof ApiError ? e.detail : 'Something went wrong');
      }
    },
  });

  function submit(e: React.FormEvent) {
    e.preventDefault();
    if (!video) return;
    setError(null);
    create.mutate({ caption: caption.trim() === '' ? null : caption.trim(), recipeId: recipe?.id ?? null, video });
  }

  return (
    <form noValidate onSubmit={submit} className="mx-auto max-w-xl">
      <header className="mb-8">
        <h1 className="font-serif text-4xl leading-[1.05] font-medium tracking-[-0.015em] text-ink sm:text-5xl">
          New post
        </h1>
        <p className="mt-2 text-[15px] text-ink-soft">Share a short video. It goes live as soon as you post it.</p>
      </header>

      {blockedReason && (
        <p role="status" className="mb-6 rounded-card border border-rule bg-tint p-4 text-[15px] font-medium text-ink">
          {BLOCKED_MESSAGES[blockedReason]}
        </p>
      )}

      <div className="space-y-6 rounded-card border border-rule bg-surface p-5 sm:p-7">
        <PostVideoField
          value={video}
          onChange={setVideo}
          onBusyChange={setVideoBusy}
          userId={profile?.id ?? ''}
          disabled={pickerDisabled || create.isPending}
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
        <Button type="submit" disabled={!video || videoBusy || create.isPending || pickerDisabled}>
          Post
        </Button>
      </div>
    </form>
  );
}
