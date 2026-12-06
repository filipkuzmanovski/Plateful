import { useState } from 'react';
import * as Dialog from '@radix-ui/react-dialog';
import { X } from 'lucide-react';
import type { Post } from '@/api/posts';
import { CommentsSection } from '@/features/recipe/CommentsSection';
import { useMyReports } from '@/features/reports/useMyReports';

/** A post's comments: a sheet over the bottom of the screen on narrow screens, a side panel from `md` up. */
export function FeedComments({ post, onClose, focusCommentId }: { post: Post; onClose: () => void; focusCommentId?: string | null }) {
  const [commentIds, setCommentIds] = useState<string[] | null>(null);
  const reports = useMyReports({ kind: 'post', id: post.id }, commentIds);
  return (
    <Dialog.Root open onOpenChange={(open) => !open && onClose()}>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-50 animate-overlay-in bg-scrim" />
        <Dialog.Content
          aria-describedby={undefined}
          className="fixed inset-x-0 bottom-0 z-50 flex max-h-[75dvh] flex-col rounded-t-card border border-rule bg-surface shadow-float md:inset-y-0 md:right-0 md:left-auto md:max-h-none md:w-[26rem] md:rounded-none md:rounded-l-card"
        >
          <div className="flex items-center justify-between border-b border-rule px-5 py-3">
            <Dialog.Title className="font-serif text-[20px] font-semibold text-ink">
              Comments <span className="font-sans text-base font-medium text-ink-soft tabular-nums">({post.commentCount})</span>
            </Dialog.Title>
            <Dialog.Close
              aria-label="Close comments"
              className="inline-flex size-11 items-center justify-center rounded-full text-ink-soft transition-colors hover:bg-tint hover:text-ink"
            >
              <X aria-hidden="true" className="size-5" />
            </Dialog.Close>
          </div>
          <div className="overflow-y-auto px-5 py-5">
            <CommentsSection
              target={{ kind: 'post', id: post.id }}
              recipeOwnerId={post.authorId}
              reported={reports.data}
              onVisibleIds={setCommentIds}
              focusCommentId={focusCommentId}
            />
          </div>
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  );
}
