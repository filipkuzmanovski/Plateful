import { useRef, useState } from 'react';
import { Link } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { getUser, getUserRecipes } from '@/api/users';
import { useAuth } from '@/auth/AuthProvider';
import { RecipeCard } from '@/components/RecipeCard';
import { Pagination } from '@/components/Pagination';
import { Button, SectionHeading, Spinner } from '@/components/ui';
import { SavedRecipesPanel } from '@/features/saved/SavedRecipesPanel';
import { SavedAiRecipes } from '@/features/ai/SavedAiRecipes';
import { PreferencesPanel } from '@/features/preferences/PreferencesPanel';
import { CookbooksPanel } from '@/features/cookbooks/CookbooksPanel';
import { UserPosts } from '@/features/posts/UserPosts';
import { ProfileHeader } from './ProfileHeader';
import { ProfileTabs } from './ProfileTabs';
import { ProfileSettings, NAME_PRIVACY } from './ProfileSettings';
import { TwoFactorSettings } from './TwoFactorSettings';

export default function MyProfilePage() {
  const { profile } = useAuth();
  const [editing, setEditing] = useState(false);
  const settingsHeading = useRef<HTMLHeadingElement>(null);
  const [page, setPage] = useState(0);

  const counts = useQuery({
    queryKey: ['user', profile?.id],
    queryFn: () => getUser(profile!.id),
    enabled: !!profile,
  });
  const recipes = useQuery({
    queryKey: ['userRecipes', profile?.id, page],
    queryFn: () => getUserRecipes(profile!.id, page),
    enabled: !!profile,
  });

  function toggleEditing() {
    setEditing((open) => !open);
    // The section mounts on this render; focus its heading once it exists.
    setTimeout(() => settingsHeading.current?.focus(), 0);
  }

  if (!profile) return <Spinner />;

  return (
    <div>
      <ProfileHeader
        user={profile}
        recipeTotal={recipes.data?.page.totalElements}
        counts={counts.data}
        countLinks
        actions={
          <Button type="button" variant="outline" aria-expanded={editing} aria-controls="settings" onClick={toggleEditing}>
            Edit profile
          </Button>
        }
      >
        <p className="mt-1 text-[15px] text-ink">
          {profile.firstName} {profile.lastName}
        </p>
        <p className="text-[13px] text-ink-soft">{NAME_PRIVACY}</p>
      </ProfileHeader>

      {editing && <ProfileSettings ref={settingsHeading} />}

      <SectionHeading>Two-factor authentication</SectionHeading>
      <section className="max-w-3xl rounded-card border border-rule bg-surface p-5 sm:p-7">
        <TwoFactorSettings />
      </section>

      <ProfileTabs
        mine={
          <>
            {recipes.isPending && <Spinner />}
            {recipes.isError && <p className="text-[15px] text-danger">Couldn't load recipes.</p>}
            {recipes.data && recipes.data.content.length === 0 && (
              <p className="rounded-card border border-dashed border-rule px-4 py-10 text-center text-[15px] text-ink-soft">
                Nothing yet —{' '}
                <Link
                  to="/recipes/new"
                  className="font-semibold text-ink underline decoration-rule underline-offset-4 transition-colors hover:decoration-ink"
                >
                  publish your first recipe
                </Link>
                .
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
          </>
        }
        posts={<UserPosts userId={profile.id} own />}
        saved={<SavedRecipesPanel />}
        cookbooks={<CookbooksPanel />}
        ai={<SavedAiRecipes />}
        preferences={<PreferencesPanel />}
        needsAttention={profile.rejectedCount}
      />
    </div>
  );
}
