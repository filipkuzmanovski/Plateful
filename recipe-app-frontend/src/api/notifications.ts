import { api, apiVoid } from './client';

export type NotificationType =
  | 'FOLLOW'
  | 'POST_COMMENT'
  | 'RECIPE_COMMENT'
  | 'POST_LIKE'
  | 'RECIPE_LIKE'
  | 'RECIPE_RATING'
  | 'COMMENT_LIKE';

export interface Notification {
  id: string;
  type: NotificationType;
  createdAt: string;
  read: boolean;
  actor: { id: string; username: string | null; avatarUrl: string | null };
  othersCount: number;
  target: { kind: 'USER' | 'POST' | 'RECIPE'; id: string; title?: string; commentId?: string; excerpt?: string };
}

export interface NotificationPage { items: Notification[]; hasMore: boolean }

export const notificationKeys = {
  unread: ['notifications', 'unread'] as const,
  list: ['notifications', 'list'] as const,
};

export const getNotifications = (page: number): Promise<NotificationPage> =>
  api(`/api/notifications?page=${page}`);

export const getUnreadCount = async (): Promise<number> =>
  (await api<{ count: number }>('/api/notifications/unread-count')).count;

/** Marks everything up to and including this notification id's time as read. */
export const markNotificationsRead = (upTo: string): Promise<void> =>
  apiVoid('/api/notifications/read', { method: 'POST', body: JSON.stringify({ upTo }) });
