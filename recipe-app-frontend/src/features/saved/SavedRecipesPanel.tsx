import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Bookmark } from 'lucide-react';
import { getSavedRecipes } from '@/api/saved';
import { RecipeCard } from '@/components/RecipeCard';
import { SavedStubCard } from './SavedStubCard';
import { Pagination } from '@/components/Pagination';
import { EmptyState, SectionHeading, Spinner } from '@/components/ui';
import { SavedPostsSection } from './SavedPostsSection';
import { useAuth } from '@/auth/AuthProvider';

/** The saved recipes section: the signed-in user's saved recipes, newest saved first; a hidden one shows as a stub under its approved title. Unsaving a card refetches this list via ['savedRecipes']. */
function SavedRecipesSection() {
  const { profile } = useAuth();
  const [page, setPage] = useState(0);
  // Keyed by user so one account's private list is never served to another in the same tab.
  // Invalidating the ['savedRecipes'] prefix still matches.
  const saved = useQuery({
    queryKey: ['savedRecipes', profile?.id, page],
    queryFn: () => getSavedRecipes(page),
    enabled: !!profile,
  });

  // Unsaving the last card of a page leaves it empty: step back to the last page that still has recipes.
  const emptyLaterPage = !!saved.data && saved.data.content.length === 0 && page > 0;
  const lastPage = saved.data ? Math.max(0, saved.data.page.totalPages - 1) : 0;
  useEffect(() => {
    if (emptyLaterPage) setPage(Math.min(page - 1, lastPage));
  }, [emptyLaterPage, page, lastPage]);

  if (saved.isPending || emptyLaterPage) return <Spinner />;
  if (saved.isError) return <p className="text-[15px] text-danger">Couldn't load saved recipes.</p>;

  if (saved.data.content.length === 0) {
    return (
      <EmptyState
        icon={Bookmark}
        action={
          <Link
            to="/"
            className="inline-flex min-h-11 items-center justify-center rounded-full bg-ink px-5 py-2 text-[15px] font-semibold whitespace-nowrap text-on-ink transition-colors duration-200 ease-out hover:bg-ink/90"
          >
            Browse recipes
          </Link>
        }
      >
        No saved recipes yet. Tap the bookmark on any recipe to save it here.
      </EmptyState>
    );
  }

  return (
    <>
      <div className="grid grid-cols-2 gap-x-4 gap-y-8 lg:grid-cols-4">
        {saved.data.content.map((item) =>
          item.kind === 'recipe' ? (
            <RecipeCard key={item.recipe.id} recipe={item.recipe} />
          ) : (
            <SavedStubCard key={item.stub.id} id={item.stub.id} approvedTitle={item.stub.approvedTitle} state={item.stub.state} />
          ),
        )}
      </div>
      <Pagination page={saved.data.page.number} totalPages={saved.data.page.totalPages} onPage={setPage} />
    </>
  );
}

/** The Saved tab: saved recipes, then saved posts. */
export function SavedRecipesPanel() {
  return (
    <>
      <h2 className="mb-4 font-serif text-[24px] font-medium tracking-[-0.015em] text-ink">Recipes</h2>
      <SavedRecipesSection />
      <SectionHeading>Posts</SectionHeading>
      <SavedPostsSection />
    </>
  );
}
