import { Link } from 'react-router';
import type { Notification } from '@/api/notifications';
import { Avatar, PLACEHOLDER_NAME } from '@/features/profile/Avatar';
import { notificationLink, notificationText, relativeTime } from './notificationText';

/** One row: avatar, sentence, time and (when unread) a dot and a tinted background. The whole row is the link. */
export default function NotificationItem({ n, myId, now }: { n: Notification; myId: string | undefined; now: Date }) {
  return (
    <li>
      <Link
        to={notificationLink(n, myId)}
        data-unread={!n.read}
        className={`flex items-start gap-3 px-3 py-3 hover:bg-tint ${n.read ? '' : 'bg-tint/60'}`}
      >
        <Avatar url={n.actor.avatarUrl} name={n.actor.username ?? PLACEHOLDER_NAME} size="md" decorative />
        <span className="min-w-0 flex-1">
          <span className="block text-[15px] text-ink">
            {!n.read && <span className="sr-only">Unread: </span>}
            {notificationText(n)}
          </span>
          <span className="block text-[13px] text-ink-soft">{relativeTime(n.createdAt, now)}</span>
        </span>
        {!n.read && <span data-testid="unread-dot" aria-hidden="true" className="mt-2 size-2 shrink-0 rounded-full bg-accent" />}
      </Link>
    </li>
  );
}
