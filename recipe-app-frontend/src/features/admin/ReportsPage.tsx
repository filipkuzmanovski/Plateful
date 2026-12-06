import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { CircleAlert, ExternalLink, Flag, ShieldX } from 'lucide-react';
import {
  MFA_SETUP_MESSAGE,
  dismissCommentReports,
  dismissPostReports,
  dismissProfile,
  dismissRecipeReports,
  getReports,
  isAdminMfaSetupRequired,
  removeComment,
  removePhoto,
  removePost,
  removeRecipe,
  resetUsername,
  type ReportedItem,
} from '@/api/admin';
import { ApiError } from '@/api/client';
import type { ReportReason } from '@/api/reports';
import { Button, EmptyState, Spinner } from '@/components/ui';
import { Avatar, PLACEHOLDER_NAME } from '@/features/profile/Avatar';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { Pagination } from '@/components/Pagination';
import { AdminMfaPanel } from './AdminMfaPanel';
import { ReasonDialog } from './ReasonDialog';

const ALREADY_HANDLED = 'This was already handled.';
const PHOTO_CHANGED = 'The photo has changed since this report.';

const REASON_LABELS: Record<ReportReason, string> = {
  spam: 'Spam',
  offensive: 'Offensive or hateful',
  unsafe: 'Unsafe food advice',
  not_food: 'Not food related',
  other: 'Other',
};

const formatDate = (iso: string) => {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? '' : d.toLocaleDateString(undefined, { dateStyle: 'medium' });
};

type Action = { type: 'dismiss' | 'remove' | 'removePhoto' | 'resetUsername'; item: ReportedItem };

const itemKey = (i: ReportedItem) => `${i.kind}-${i.id}`;

/** A 404 (gone) or 409 (no open reports left) means someone else got there first. */
const isAlreadyHandled = (e: unknown) => e instanceof ApiError && (e.status === 404 || e.status === 409);

const KIND_LABELS: Record<ReportedItem['kind'], string> = {
  recipe: 'Recipe',
  comment: 'Comment',
  post: 'Post',
  profile: 'Profile',
};

/** Where Open leads: a recipe or post to its page, a comment to its recipe or post with the comment brought into view. */
const openPath = (i: ReportedItem) => {
  if (i.kind === 'profile') return `/users/${i.id}`;
  const base = i.postId ? `/posts/${i.postId}` : `/recipes/${i.recipeId}`;
  return i.kind === 'comment' ? `${base}?comment=${encodeURIComponent(i.id)}` : base;
};

/** The current and the reported photo and username side by side, with the real name, so an admin can compare. */
function ProfileCompare({ item }: { item: ReportedItem }) {
  const [reportedFailed, setReportedFailed] = useState(false);
  const current = item.username ?? PLACEHOLDER_NAME;
  const reported = item.reportedUsername ?? PLACEHOLDER_NAME;
  return (
    <div className="mt-2">
      <div className="flex flex-wrap gap-6">
        <div className="flex items-center gap-3">
          <Avatar url={item.avatarUrl ?? null} name={current} size="lg" decorative />
          <div>
            <p className="text-[13px] text-ink-soft">Now</p>
            <p className="font-semibold text-ink">@{current}</p>
          </div>
        </div>
        <div className="flex items-center gap-3">
          {!item.reportedAvatarUrl ? (
            <span className="text-[14px] text-ink-soft">No photo</span>
          ) : reportedFailed ? (
            <span className="text-[14px] text-ink-soft">Photo already replaced.</span>
          ) : (
            <img
              src={item.reportedAvatarUrl}
              alt=""
              onError={() => setReportedFailed(true)}
              className="size-16 shrink-0 rounded-full object-cover sm:size-20"
            />
          )}
          <div>
            <p className="text-[13px] text-ink-soft">When reported</p>
            <p className="font-semibold text-ink">@{reported}</p>
          </div>
        </div>
      </div>
      {item.authorName && <p className="mt-2 text-[14px] text-ink-soft">Real name: {item.authorName}</p>}
    </div>
  );
}

function ReportEntry({
  item,
  onDismiss,
  onRemove,
  onRemovePhoto,
  onResetUsername,
}: {
  item: ReportedItem;
  onDismiss: () => void;
  onRemove: () => void;
  onRemovePhoto: () => void;
  onResetUsername: () => void;
}) {
  const isProfile = item.kind === 'profile';
  const people = item.openCount === 1 ? '1 person' : `${item.openCount} people`;
  const posted = formatDate(item.postedAt);
  return (
    <article className="rounded-card border border-rule bg-surface p-4 sm:p-5">
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-[13px] font-semibold tracking-wide text-ink-soft uppercase">
          {KIND_LABELS[item.kind]}
        </span>
        {item.hidden && (
          <span className="rounded-full border border-danger/50 px-2 py-0.5 text-[12px] font-semibold text-danger">Hidden</span>
        )}
      </div>
      {item.kind === 'post' && item.posterUrl && (
        <img src={item.posterUrl} alt="" className="mt-2 h-32 w-auto rounded-md bg-tint object-cover" />
      )}
      {isProfile ? (
        <ProfileCompare item={item} />
      ) : item.kind === 'recipe' ? (
        <h2 className="mt-1.5 font-serif text-[22px] leading-snug font-semibold break-words text-ink">{item.text}</h2>
      ) : item.kind === 'post' && !item.text ? (
        <p className="mt-1.5 text-base text-ink-soft">No caption</p>
      ) : (
        <p className="mt-1.5 text-base leading-relaxed break-words whitespace-pre-line text-ink">{item.text}</p>
      )}
      {!isProfile && (
        <p className="mt-1.5 text-[14px] text-ink-soft">
          {item.authorName ?? 'Imported recipe'}
          {posted && ` · ${posted}`}
        </p>
      )}
      <p className="mt-3 text-[15px] font-semibold text-ink">Reported by {people}</p>
      <ul className="mt-2 space-y-2">
        {item.reports.map((r, idx) => (
          <li key={idx} className="rounded-lg bg-tint px-3 py-2 text-[14px] text-ink">
            <div className="flex flex-wrap items-baseline justify-between gap-x-3">
              <span className="font-semibold">{REASON_LABELS[r.reason] ?? r.reason}</span>
              <span className="text-ink-soft">{formatDate(r.createdAt)}</span>
            </div>
            {r.note && <p className="mt-0.5 break-words text-ink-soft">{r.note}</p>}
          </li>
        ))}
      </ul>
      <div className="mt-4 flex flex-wrap gap-2">
        <Link
          to={openPath(item)}
          className="inline-flex min-h-11 items-center justify-center gap-2 rounded-full border border-field bg-surface px-5 py-2 text-[15px] font-semibold text-ink transition-colors hover:bg-tint"
        >
          <ExternalLink aria-hidden="true" className="size-4" />
          Open
        </Link>
        <Button variant="outline" onClick={onDismiss}>Dismiss</Button>
        {isProfile ? (
          <>
            {item.avatarUrl && (
              <Button variant="danger" onClick={onRemovePhoto}>
                <ShieldX aria-hidden="true" className="size-4" />
                Remove photo
              </Button>
            )}
            <Button variant="danger" onClick={onResetUsername}>
              <ShieldX aria-hidden="true" className="size-4" />
              Reset username
            </Button>
          </>
        ) : (
          <Button variant="danger" onClick={onRemove}>
            <ShieldX aria-hidden="true" className="size-4" />
            Remove
          </Button>
        )}
      </div>
    </article>
  );
}

/** The admin queue of reported recipes, posts and comments: open the item, dismiss the reports, or remove it. */
export default function ReportsPage() {
  const queryClient = useQueryClient();
  const [page, setPage] = useState(0);
  const [action, setAction] = useState<Action | null>(null);
  const [reasonError, setReasonError] = useState<string | null>(null);
  const [handled, setHandled] = useState<string | null>(null);

  const query = useQuery({ queryKey: ['admin', 'reports', page], queryFn: () => getReports(page), retry: false });

  // Removing the last entry of a later page leaves it empty: step back.
  const empty = query.data?.content.length === 0;
  useEffect(() => {
    if (empty && page > 0) setPage(page - 1);
  }, [empty, page]);

  const refresh = (recipeCaches: boolean) => {
    void queryClient.invalidateQueries({ queryKey: ['admin', 'reports'] });
    void queryClient.invalidateQueries({ queryKey: ['admin', 'reportCount'] });
    if (recipeCaches) {
      void queryClient.invalidateQueries({ queryKey: ['recipes'] });
      void queryClient.invalidateQueries({ queryKey: ['recipe'] });
      void queryClient.invalidateQueries({ queryKey: ['userPosts'] });
      void queryClient.invalidateQueries({ queryKey: ['savedPosts'] });
    }
  };

  const act = useMutation({
    mutationFn: ({ type, item, reason }: Action & { reason?: string }) => {
      if (type === 'dismiss') {
        if (item.kind === 'profile') return dismissProfile(item.id);
        if (item.kind === 'post') return dismissPostReports(item.id);
        return item.kind === 'recipe' ? dismissRecipeReports(item.id) : dismissCommentReports(item.id);
      }
      if (type === 'removePhoto') return removePhoto(item.id, reason!);
      if (type === 'resetUsername') return resetUsername(item.id, reason!);
      if (item.kind === 'post') return removePost(item.id, reason!);
      return item.kind === 'recipe' ? removeRecipe(item.id, reason!) : removeComment(item.id, reason!);
    },
    onSuccess: (_data, { type, item }) => {
      setAction(null);
      setHandled(null);
      toast.success(
        type === 'dismiss'
          ? 'Reports dismissed'
          : type === 'removePhoto'
            ? 'Photo removed'
            : type === 'resetUsername'
              ? 'Username reset'
              : `${KIND_LABELS[item.kind]} removed`,
      );
      refresh(true);
    },
    onError: (e) => {
      if (e instanceof ApiError && e.status === 409 && e.code === 'photo_changed') {
        setAction(null);
        setHandled(PHOTO_CHANGED);
        refresh(false);
      } else if (isAlreadyHandled(e)) {
        setAction(null);
        setHandled(ALREADY_HANDLED);
        refresh(false);
      } else if (isAdminMfaSetupRequired(e)) {
        toast.error(MFA_SETUP_MESSAGE);
      } else if (e instanceof ApiError && e.errors?.reason) {
        setReasonError(e.errors.reason);
      } else {
        toast.error(e instanceof ApiError ? e.detail : "Couldn't complete that");
      }
    },
  });

  if (query.isError && isAdminMfaSetupRequired(query.error)) return <AdminMfaPanel />;
  if (query.isPending) return <Spinner />;
  if (query.isError && !query.data) return <EmptyState icon={CircleAlert}>Couldn't load the reports.</EmptyState>;

  const { content, page: paging } = query.data;
  const dismissing = action?.type === 'dismiss' ? action.item : null;
  const removing = action && action.type !== 'dismiss' ? action : null;
  const itemWord = (a: Action) => KIND_LABELS[a.item.kind].toLowerCase();
  const removeLabel = !removing
    ? 'Remove item'
    : removing.type === 'removePhoto'
      ? 'Remove photo'
      : removing.type === 'resetUsername'
        ? 'Reset username'
        : `Remove ${itemWord(removing)}`;

  return (
    <div className="mx-auto max-w-3xl">
      <h1 className="font-serif text-[32px] font-semibold tracking-[-0.015em] text-ink">Reports</h1>
      {handled && (
        <p role="alert" className="mt-4 text-[15px] font-medium text-danger">{handled}</p>
      )}
      {content.length === 0 ? (
        <EmptyState icon={Flag}>No open reports.</EmptyState>
      ) : (
        <div className="mt-6 space-y-4">
          {content.map((item) => (
            <ReportEntry
              key={itemKey(item)}
              item={item}
              onDismiss={() => { setHandled(null); setAction({ type: 'dismiss', item }); }}
              onRemove={() => { setHandled(null); setReasonError(null); setAction({ type: 'remove', item }); }}
              onRemovePhoto={() => { setHandled(null); setReasonError(null); setAction({ type: 'removePhoto', item }); }}
              onResetUsername={() => { setHandled(null); setReasonError(null); setAction({ type: 'resetUsername', item }); }}
            />
          ))}
        </div>
      )}
      <Pagination page={paging.number} totalPages={paging.totalPages} onPage={(p) => { setHandled(null); setPage(p); }} />

      <ConfirmDialog
        open={dismissing !== null}
        title="Dismiss these reports?"
        description="The item will show again."
        confirmLabel="Dismiss"
        busy={act.isPending}
        onConfirm={() => { if (action && !act.isPending) act.mutate(action); }}
        onCancel={() => setAction(null)}
      />
      <ReasonDialog
        open={removing !== null}
        title={removing && removing.type !== 'remove' ? `${removeLabel}?` : `Remove this ${removing ? itemWord(removing) : 'item'}?`}
        description={
          removing && removing.type !== 'remove'
            ? 'The person will get an email with your reason.'
            : 'The author will get an email with your reason.'
        }
        confirmLabel={removeLabel}
        busy={act.isPending}
        error={reasonError}
        onCancel={() => setAction(null)}
        onEdit={() => setReasonError(null)}
        onSubmit={(reason) => {
          if (!action) return;
          setReasonError(null);
          act.mutate({ ...action, reason });
        }}
      />
    </div>
  );
}
