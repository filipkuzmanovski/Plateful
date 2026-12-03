import type { UserDisplay } from '@/lib/types';
import { Avatar, PLACEHOLDER_NAME } from './Avatar';
import { userLabel } from './UserBadge';

/**
 * The serif banner shared by the profile pages: the photo (or initial) beside "@username",
 * with a recipe count once it is known.
 */
export function ProfileHeader({
  user,
  recipeTotal,
}: {
  user: Pick<UserDisplay, 'username' | 'avatarUrl'>;
  recipeTotal?: number;
}) {
  return (
    <header className="flex items-center gap-4 sm:gap-6">
      <Avatar url={user.avatarUrl} name={user.username ?? PLACEHOLDER_NAME} size="lg" tone="ink" />
      <div className="min-w-0">
        <h1 className="font-serif text-4xl leading-tight font-medium tracking-[-0.015em] break-words text-ink sm:text-5xl">
          {userLabel(user)}
        </h1>
        {recipeTotal !== undefined && recipeTotal > 0 && (
          <p className="mt-1 text-[15px] text-ink-soft tabular-nums">
            {recipeTotal} {recipeTotal === 1 ? 'recipe' : 'recipes'} shared
          </p>
        )}
      </div>
    </header>
  );
}
