import { ApiError, api, apiVoid } from './client';
import type { ReportReason } from './reports';
import type { Page } from '@/lib/types';

export interface ReportEntry {
  reason: ReportReason;
  note: string | null;
  createdAt: string;
}

/** One reported recipe or comment in the admin queue. Never carries who reported it. */
export interface ReportedItem {
  kind: 'recipe' | 'comment' | 'post' | 'profile';
  id: string;
  /** The recipe itself, or a recipe comment's recipe; null for a post and a post comment. */
  recipeId: string | null;
  /** The post itself, or a post comment's post; null for a recipe and a recipe comment. */
  postId: string | null;
  /** A comment's text, a recipe's title, or a post's caption (may be empty). */
  text: string | null;
  /** Set for a post only. */
  posterUrl: string | null;
  /** Null for an imported recipe. */
  authorName: string | null;
  postedAt: string;
  openCount: number;
  hidden: boolean;
  /** Oldest first. */
  reports: ReportEntry[];
  /** Profile only: the person's current username and photo. */
  username?: string | null;
  avatarUrl?: string | null;
  /** Profile only: what the newest open report saw; reportedAvatarUrl is null when no photo was reported. */
  reportedUsername?: string | null;
  reportedAvatarUrl?: string | null;
}

/** The reported items waiting for an admin, in the order the server ranks them. */
export const getReports = (page: number): Promise<Page<ReportedItem>> =>
  api(`/api/admin/reports?page=${page}`);

/** The number of reported items waiting for an admin. */
export const getReportCount = async (): Promise<number> =>
  (await api<{ count: number }>('/api/admin/reports/count')).count;

/** Closes the open reports on a recipe without removing it; a hidden recipe shows again. */
export const dismissRecipeReports = (id: string) =>
  apiVoid(`/api/admin/reports/recipes/${encodeURIComponent(id)}/dismiss`, { method: 'POST' });

/** Closes the open reports on a comment without removing it; a hidden comment shows again. */
export const dismissCommentReports = (id: string) =>
  apiVoid(`/api/admin/reports/comments/${encodeURIComponent(id)}/dismiss`, { method: 'POST' });

/** Closes the open reports on a post without removing it; a hidden post shows again. */
export const dismissPostReports = (id: string) =>
  apiVoid(`/api/admin/reports/posts/${encodeURIComponent(id)}/dismiss`, { method: 'POST' });

/** An admin takes down any recipe; its author is emailed the reason. */
export const removeRecipe = (id: string, reason: string) =>
  apiVoid(`/api/admin/recipes/${encodeURIComponent(id)}/remove`, {
    method: 'POST',
    body: JSON.stringify({ reason }),
  });

/** An admin takes down any comment; its author is emailed the reason. */
export const removeComment = (id: string, reason: string) =>
  apiVoid(`/api/admin/comments/${encodeURIComponent(id)}/remove`, {
    method: 'POST',
    body: JSON.stringify({ reason }),
  });

/** Shown instead of the server's 403 text when an admin tries a moderation action before setting up 2FA. */
export const MFA_SETUP_MESSAGE = 'Set up two-factor authentication to remove content.';

/** True for the 403 an admin gets until they have set up two-factor authentication. */
export const isAdminMfaSetupRequired = (e: unknown): boolean =>
  e instanceof ApiError && e.status === 403 && e.code === 'admin_mfa_setup_required';

/** An admin takes down any post; its author is emailed the reason. */
export const removePost = (id: string, reason: string) =>
  apiVoid(`/api/admin/posts/${encodeURIComponent(id)}/remove`, {
    method: 'POST',
    body: JSON.stringify({ reason }),
  });

/** Closes the open reports on a person's profile without acting on it. */
export const dismissProfile = (id: string) =>
  apiVoid(`/api/admin/reports/users/${encodeURIComponent(id)}/dismiss`, { method: 'POST' });

/** An admin removes a person's photo; 409 photo_changed when it is no longer the reported one. */
export const removePhoto = (id: string, reason: string) =>
  apiVoid(`/api/admin/users/${encodeURIComponent(id)}/remove-photo`, {
    method: 'POST',
    body: JSON.stringify({ reason }),
  });

/** An admin resets a person's username (they pick a new one); the person is told the reason. */
export const resetUsername = (id: string, reason: string) =>
  apiVoid(`/api/admin/users/${encodeURIComponent(id)}/reset-username`, {
    method: 'POST',
    body: JSON.stringify({ reason }),
  });
