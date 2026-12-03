import { api, apiVoid } from './client';
import type { ContentTarget } from '@/lib/types';

export type ReportReason = 'spam' | 'offensive' | 'unsafe' | 'not_food' | 'other';
export type ReportTarget = { recipeId: string } | { postId: string } | { commentId: string } | { userId: string };
export interface MyReports { recipeIds: string[]; postIds: string[]; commentIds: string[] }

export const reportContent = (target: ReportTarget, reason: ReportReason, note: string | null) =>
  apiVoid('/api/reports', { method: 'POST', body: JSON.stringify({ ...target, reason, note }) });

/** Which of this recipe or post and these comments the signed-in user already reported. */
export const getMyReports = (target: ContentTarget, commentIds: string[]): Promise<MyReports> => {
  const params = new URLSearchParams({ [target.kind === 'recipe' ? 'recipeId' : 'postId']: target.id });
  for (const id of commentIds) params.append('commentIds', id);
  return api(`/api/reports/mine?${params}`);
};
