import { Link } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { searchUsers } from '@/api/users';
import { useAuth } from '@/auth/AuthProvider';
import { Avatar, PLACEHOLDER_NAME } from '@/features/profile/Avatar';
import { followers } from '@/features/profile/ProfileHeader';

const MAX_SHOWN = 8;
const MAX_QUERY = 20; // the server refuses longer queries; recipe search still runs

/** The "People" row above the recipe results: up to eight usernames that contain the search text. Nothing without matches. */
export function PeopleRow({ q }: { q: string }) {
  const { profile } = useAuth();
  const people = useQuery({
    queryKey: ['people-search', q],
    queryFn: () => searchUsers(q),
    enabled: q.length > 0 && q.length <= MAX_QUERY,
    staleTime: 30_000,
  });
  const shown = q.length > 0 ? (people.data ?? []).slice(0, MAX_SHOWN) : [];
  if (shown.length === 0) return null;

  return (
    <section aria-labelledby="people-heading" className="mb-8">
      <h2 id="people-heading" className="mb-3 font-serif text-2xl font-medium text-ink">
        People
      </h2>
      <ul className="grid grid-cols-1 gap-x-4 gap-y-1 sm:grid-cols-2 lg:grid-cols-4">
        {shown.map((person) => (
          <li key={person.id}>
            <Link
              to={person.id === profile?.id ? '/me' : `/users/${person.id}`}
              className="flex min-h-11 items-center gap-3 rounded-xl p-2 transition-colors duration-200 hover:bg-tint"
            >
              <Avatar url={person.avatarUrl} name={person.username ?? PLACEHOLDER_NAME} size="md" decorative />
              <span className="min-w-0">
                <span className="block truncate text-[15px] font-semibold text-ink">{person.username}</span>
                <span className="block text-[13px] text-ink-soft tabular-nums">{followers(person.followerCount)}</span>
              </span>
            </Link>
          </li>
        ))}
      </ul>
    </section>
  );
}
