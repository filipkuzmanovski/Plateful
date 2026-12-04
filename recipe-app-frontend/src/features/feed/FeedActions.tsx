import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Bookmark, Ellipsis, Heart, MessageCircle, Pencil, Share2, Trash2, type LucideIcon } from 'lucide-react';
import { toast } from 'sonner';
import { ApiError } from '@/api/client';
import { deletePost, likePost, savePost, unlikePost, unsavePost, type Post } from '@/api/posts';
import { useSignInGate } from '@/auth/useSignInGate';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { BlockDialog } from '@/features/profile/BlockDialog';
import { ReportButton } from '@/features/reports/ReportButton';
import { useMyReports } from '@/features/reports/useMyReports';
import { patchPost, removePostFromFeed } from './useFeed';

const railButton =
  'flex min-h-11 min-w-11 flex-col items-center justify-center gap-0.5 rounded-full bg-stage/50 px-2 py-2 text-[13px] font-semibold text-on-stage tabular-nums transition-colors hover:bg-stage/70 aria-disabled:cursor-wait';

function RailButton({
  icon: Icon,
  label,
  count,
  filled,
  pressed,
  pending,
  onClick,
}: {
  icon: LucideIcon;
  label: string;
  count?: number;
  filled?: boolean;
  pressed?: boolean;
  pending?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      aria-label={label}
      aria-pressed={pressed}
      aria-disabled={pending || undefined}
      onClick={() => { if (!pending) onClick(); }}
      className={railButton}
    >
      <Icon aria-hidden="true" className={`size-6 ${filled ? 'fill-accent text-accent' : 'fill-transparent'}`} strokeWidth={1.75} />
      {count !== undefined && <span>{count}</span>}
    </button>
  );
}

/** Report, for someone else's post. Mounted only while the menu is open, so the "already reported" lookup waits for it. */
function ReportEntry({ postId }: { postId: string }) {
  const reports = useMyReports({ kind: 'post', id: postId }, []);
  return (
    <ReportButton
      variant="inline"
      title="Report this post"
      target={{ postId }}
      reported={reports.data?.postIds.includes(postId) ?? false}
    />
  );
}

const menuItem =
  'flex min-h-11 w-full items-center gap-2.5 rounded-lg px-3 text-left text-[15px] text-ink transition-colors hover:bg-tint';

function MoreMenu({ post, onBlocked }: { post: Post; onBlocked: () => void }) {
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onPointer = (e: MouseEvent) => {
      const target = e.target as Element;
      // A dialog opened from the menu (Report) is portaled out of it; clicking inside must not unmount it.
      if (ref.current && !ref.current.contains(target) && !target.closest('[role="dialog"]')) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape' && !document.querySelector('[role="dialog"]')) setOpen(false); };
    document.addEventListener('mousedown', onPointer);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('mousedown', onPointer);
      document.removeEventListener('keydown', onKey);
    };
  }, [open]);

  const remove = useMutation({
    mutationFn: () => deletePost(post.id),
    onSuccess: () => {
      setConfirming(false);
      setOpen(false);
      removePostFromFeed(queryClient, post.id);
      void queryClient.invalidateQueries({ queryKey: ['userPosts'] });
      void queryClient.invalidateQueries({ queryKey: ['savedPosts'] });
      toast.success('Post deleted');
    },
    onError: (e) => {
      setConfirming(false);
      toast.error(e instanceof ApiError ? e.detail : 'Something went wrong');
    },
  });

  return (
    <div ref={ref} className="relative">
      <button
        type="button"
        aria-label="More"
        aria-expanded={open}
        aria-haspopup="true"
        onClick={() => setOpen((v) => !v)}
        className={railButton}
      >
        <Ellipsis aria-hidden="true" className="size-6" strokeWidth={1.75} />
      </button>
      {open && (
        <div className="absolute right-full bottom-0 z-20 mr-2 w-56 rounded-card border border-rule bg-surface p-1.5 shadow-float">
          {post.mine ? (
            <>
              <Link to={`/posts/${post.id}/edit`} className={menuItem}>
                <Pencil aria-hidden="true" className="size-4 text-ink-soft" />
                Edit
              </Link>
              <button type="button" className={`${menuItem} hover:!bg-danger/10`} onClick={() => setConfirming(true)}>
                <Trash2 aria-hidden="true" className="size-4 text-danger" />
                Delete
              </button>
            </>
          ) : (
            <>
              <ReportEntry postId={post.id} />
              <BlockDialog
                user={{ id: post.authorId, username: post.authorUsername, avatarUrl: post.authorAvatarUrl }}
                onBlocked={() => {
                  setOpen(false);
                  onBlocked();
                }}
              />
            </>
          )}
        </div>
      )}
      <ConfirmDialog
        open={confirming}
        title="Delete this post?"
        description="This can't be undone."
        confirmLabel="Delete"
        busy={remove.isPending}
        onConfirm={() => remove.mutate()}
        onCancel={() => setConfirming(false)}
      />
    </div>
  );
}

/**
 * Flips one yes/no field of a post at once and puts it back when the request fails; the feed is not refetched,
 * so the post stays where it is. `request(true)` turns it on.
 */
function useFlip(
  post: Post,
  flip: (p: Post) => Post,
  request: (on: boolean) => Promise<void>,
  errorMessage: string,
  after?: () => void,
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: request,
    onMutate: () => patchPost(queryClient, post.id, flip),
    onError: () => {
      patchPost(queryClient, post.id, flip); // flipping again undoes it
      toast.error(errorMessage);
    },
    onSettled: after,
  });
}

/** The right-hand rail: like, comments, save, share, and the More menu (Block runs `onBlocked` once saved). */
export function FeedActions({
  post,
  onOpenComments,
  onBlocked,
}: {
  post: Post;
  onOpenComments: () => void;
  onBlocked: () => void;
}) {
  const queryClient = useQueryClient();
  const { signedIn, goToSignIn } = useSignInGate();

  const like = useFlip(
    post,
    (p) => ({ ...p, likedByMe: !p.likedByMe, likeCount: Math.max(0, p.likeCount + (p.likedByMe ? -1 : 1)) }),
    (on) => (on ? likePost(post.id) : unlikePost(post.id)),
    "Couldn't update your like. Please try again.",
  );
  const save = useFlip(
    post,
    (p) => ({ ...p, savedByMe: !p.savedByMe }),
    (on) => (on ? savePost(post.id) : unsavePost(post.id)),
    "Couldn't update your save. Please try again.",
    () => void queryClient.invalidateQueries({ queryKey: ['savedPosts'] }),
  );

  const share = async () => {
    try {
      await navigator.clipboard.writeText(`${window.location.origin}/posts/${post.id}`);
      toast.success('Link copied');
    } catch {
      toast.error("Couldn't copy the link.");
    }
  };

  // Signed-out visitors who press like, save or comment go to sign-in, as on recipes.
  const gated = (run: () => void) => () => (signedIn ? run() : goToSignIn());
  return (
    <div className="absolute right-2 bottom-24 z-10 flex flex-col items-center gap-3">
      <RailButton
        icon={Heart}
        label={post.likedByMe ? 'Unlike post' : 'Like post'}
        count={post.likeCount}
        filled={post.likedByMe}
        pressed={post.likedByMe}
        pending={like.isPending}
        onClick={gated(() => like.mutate(!post.likedByMe))}
      />
      <RailButton icon={MessageCircle} label="Comments" count={post.commentCount} onClick={gated(onOpenComments)} />
      <RailButton
        icon={Bookmark}
        label={post.savedByMe ? 'Unsave post' : 'Save post'}
        filled={post.savedByMe}
        pressed={post.savedByMe}
        pending={save.isPending}
        onClick={gated(() => save.mutate(!post.savedByMe))}
      />
      <RailButton icon={Share2} label="Share post" onClick={() => void share()} />
      {signedIn && <MoreMenu post={post} onBlocked={onBlocked} />}
    </div>
  );
}
