import { useState } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { useAuth } from '@/auth/AuthProvider';
import { unblock } from '@/api/follows';
import { getUser, getUserRecipes } from '@/api/users';
import { RecipeCard } from '@/components/RecipeCard';
import { Pagination } from '@/components/Pagination';
import { UserRoundX } from 'lucide-react';
import { Button, EmptyState, SectionHeading, Spinner } from '@/components/ui';
import { UserPosts } from '@/features/posts/UserPosts';
import { FollowButton } from './FollowButton';
import { ProfileHeader } from './ProfileHeader';
import { ProfileMenu } from './ProfileMenu';
import { userLabel } from './UserBadge';
import type { Profile } from '@/lib/types';

/** What the blocker sees instead of the profile. Unblocking does not bring a follow back. */
function BlockedStub({ user }: { user: Profile }) {
  const queryClient = useQueryClient();
  const undo = useMutation({
    mutationFn: () => unblock(user.id),
    onSuccess: () => {
      for (const key of [['user', user.id], ['feed'], ['userPosts'], ['userRecipes']]) {
        void queryClient.invalidateQueries({ queryKey: key });
      }
    },
    onError: () => toast.error("Couldn't unblock. Please try again."),
  });
  return (
    <div className="flex flex-col items-center gap-4 rounded-card border border-dashed border-rule px-4 py-12 text-center">
      <p className="text-[17px] text-ink">You blocked {userLabel(user)}.</p>
      <Button type="button" variant="outline" disabled={undo.isPending} onClick={() => undo.mutate()}>Unblock</Button>
    </div>
  );
}

function PublicProfileContent({ id }: { id: string }) {
  const [page, setPage] = useState(0);
  const { profile, status } = useAuth();
  const user = useQuery({ queryKey: ['user', id], queryFn: () => getUser(id) });
  const recipes = useQuery({
    queryKey: ['userRecipes', id, page],
    queryFn: () => getUserRecipes(id, page),
    enabled: !user.data?.blockedByMe,
  });

  if (user.isPending) return <Spinner />;
  if (user.isError) return <EmptyState icon={UserRoundX}>User not found.</EmptyState>;

  if (user.data.blockedByMe) return <BlockedStub user={user.data} />;

  const mine = profile?.id === user.data.id;
  return (
    <div>
      <ProfileHeader
        user={user.data}
        recipeTotal={recipes.data?.page.totalElements}
        counts={user.data}
        actions={
          mine ? undefined : (
            <>
              <FollowButton user={user.data} />
              {status === 'ready' && <ProfileMenu user={user.data} />}
            </>
          )
        }
      />
      <SectionHeading>Recipes</SectionHeading>
      {recipes.isPending && <Spinner />}
      {recipes.isError && <p className="text-[15px] text-danger">Couldn't load recipes.</p>}
      {recipes.data && recipes.data.content.length === 0 && (
        <p className="rounded-card border border-dashed border-rule px-4 py-10 text-center text-[15px] text-ink-soft">
          No recipes published yet.
        </p>
      )}
      {recipes.data && recipes.data.content.length > 0 && (
        <>
          <div className="grid grid-cols-2 gap-x-4 gap-y-8 lg:grid-cols-4">
            {recipes.data.content.map((r) => <RecipeCard key={r.id} recipe={r} />)}
          </div>
          <Pagination page={recipes.data.page.number} totalPages={recipes.data.page.totalPages} onPage={setPage} />
        </>
      )}
      <SectionHeading>Posts</SectionHeading>
      <UserPosts userId={id} />
    </div>
  );
}

export default function PublicProfilePage() {
  const { id } = useParams<{ id: string }>();
  return <PublicProfileContent key={id} id={id!} />;
}
