import { Link } from 'react-router';
import type { UserDisplay } from '@/lib/types';
import { Avatar, PLACEHOLDER_NAME } from './Avatar';

/** The label shown for a person: "@username", or "Plateful cook" when they have none. */
export const userLabel = (user: Pick<UserDisplay, 'username'>) =>
  user.username ? `@${user.username}` : PLACEHOLDER_NAME;

/** Avatar plus "@username" (or "Plateful cook"), optionally linking to the public profile. */
export function UserBadge({ user, link = false }: { user: UserDisplay; link?: boolean }) {
  const content = (
    <>
      <Avatar url={user.avatarUrl} name={user.username ?? PLACEHOLDER_NAME} size="sm" decorative />
      <span className="font-semibold">{userLabel(user)}</span>
    </>
  );
  const cls = 'inline-flex items-center gap-2';
  if (!link) return <span className={cls}>{content}</span>;
  return (
    <Link to={`/users/${user.id}`} className={`${cls} hover:underline`}>
      {content}
    </Link>
  );
}
