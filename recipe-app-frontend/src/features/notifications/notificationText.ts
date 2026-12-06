import type { Notification } from '@/api/notifications';
import { PLACEHOLDER_NAME } from '@/features/profile/Avatar';

/** "@ana" or "@ana and 3 others" (singular "1 other"). A missing username reads "@Plateful cook". */
function who(n: Notification): string {
  const name = `@${n.actor.username ?? PLACEHOLDER_NAME}`;
  if (n.othersCount <= 0) return name;
  return `${name} and ${n.othersCount} ${n.othersCount === 1 ? 'other' : 'others'}`;
}

/** The sentence of a notification row, e.g. "@ana commented on your post: Looks great". */
export function notificationText(n: Notification): string {
  const title = n.target.title ?? '';
  const excerpt = n.target.excerpt ?? '';
  switch (n.type) {
    case 'FOLLOW': return `${who(n)} followed you`;
    case 'POST_COMMENT': return `${who(n)} commented on your post: ${excerpt}`;
    case 'RECIPE_COMMENT': return `${who(n)} commented on your recipe ${title}: ${excerpt}`;
    case 'POST_LIKE': return `${who(n)} liked your post`;
    case 'RECIPE_LIKE': return `${who(n)} liked your recipe ${title}`;
    case 'RECIPE_RATING': return `${who(n)} rated your recipe ${title}`;
    case 'COMMENT_LIKE': return `${who(n)} liked your comment`;
  }
}

/** Where a row goes. A USER target that is the signed-in user goes to /me. */
export function notificationLink(n: Notification, myId: string | undefined): string {
  const { kind, id, commentId } = n.target;
  const query = commentId ? `?comment=${encodeURIComponent(commentId)}` : '';
  if (kind === 'USER') return id === myId ? '/me' : `/users/${id}`;
  return kind === 'POST' ? `/posts/${id}${query}` : `/recipes/${id}${query}`;
}

const MIN = 60_000;
const HOUR = 60 * MIN;
const DAY = 24 * HOUR;

/** "just now", "5 min ago", "3 h ago", "2 d ago" (under 7 days), else "12 Nov" (with the year when it is not this year). */
export function relativeTime(iso: string, now: Date): string {
  const then = new Date(iso);
  const diff = Math.max(0, now.getTime() - then.getTime());
  if (diff < MIN) return 'just now';
  if (diff < HOUR) return `${Math.floor(diff / MIN)} min ago`;
  if (diff < DAY) return `${Math.floor(diff / HOUR)} h ago`;
  if (diff < 7 * DAY) return `${Math.floor(diff / DAY)} d ago`;
  const sameYear = then.getFullYear() === now.getFullYear();
  return then.toLocaleDateString('en-GB', sameYear
    ? { day: 'numeric', month: 'short' }
    : { day: 'numeric', month: 'short', year: 'numeric' });
}
