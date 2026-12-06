import type { ReactNode } from 'react';
import { Link } from 'react-router';
import type { UserDisplay } from '@/lib/types';
import { Avatar, PLACEHOLDER_NAME } from './Avatar';
import { userLabel } from './UserBadge';

export const followers = (n: number) => `${n} ${n === 1 ? 'follower' : 'followers'}`;

/**
 * The serif banner shared by the profile pages: the photo (or initial) beside "@username", then
 * "N followers · N following" (links on my own profile), a recipe count once it is known, and any extras.
 */
export function ProfileHeader({
  user,
  recipeTotal,
  counts,
  countLinks = false,
  actions,
  children,
}: {
  user: Pick<UserDisplay, 'username' | 'avatarUrl'>;
  recipeTotal?: number;
  counts?: { followerCount: number; followingCount: number };
  /** Make the counts link to /me/followers and /me/following (my own profile only). */
  countLinks?: boolean;
  /** Buttons beside the name (Follow, More). */
  actions?: ReactNode;
  /** Extra lines under the counts. */
  children?: ReactNode;
}) {
  return (
    <header className="flex items-center gap-4 sm:gap-6">
      <Avatar url={user.avatarUrl} name={user.username ?? PLACEHOLDER_NAME} size="lg" tone="ink" decorative />
      <div className="min-w-0 flex-1">
        <h1 className="font-serif text-4xl leading-tight font-medium tracking-[-0.015em] break-words text-ink sm:text-5xl">
          {userLabel(user)}
        </h1>
        {counts && !countLinks && (
          <p className="mt-1 text-[15px] text-ink-soft tabular-nums">
            {`${followers(counts.followerCount)} · ${counts.followingCount} following`}
          </p>
        )}
        {counts && countLinks && (
          <p className="mt-1 text-[15px] text-ink-soft tabular-nums">
            <Link to="/me/followers" className="underline decoration-rule underline-offset-4 hover:decoration-ink">
              {followers(counts.followerCount)}
            </Link>
            {' · '}
            <Link to="/me/following" className="underline decoration-rule underline-offset-4 hover:decoration-ink">
              {`${counts.followingCount} following`}
            </Link>
          </p>
        )}
        {recipeTotal !== undefined && recipeTotal > 0 && (
          <p className="mt-1 text-[15px] text-ink-soft tabular-nums">
            {recipeTotal} {recipeTotal === 1 ? 'recipe' : 'recipes'} shared
          </p>
        )}
        {children}
      </div>
      {actions && <div className="flex shrink-0 items-center gap-2">{actions}</div>}
    </header>
  );
}
