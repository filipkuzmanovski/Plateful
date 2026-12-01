import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import { server } from '@/test/server';
import { renderApp } from '@/test/utils';
import { pageOf, postFixture, profileFixture, recipeFixture } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';
import type { SavedItem } from '@/lib/types';

const BASE = 'http://localhost:8080';

vi.mock('@/auth/supabaseClient', () => ({
  supabase: {
    auth: {
      getSession: async () => ({
        data: { session: { access_token: 't', user: { id: 'u-1', email: 'jane@example.com' } } },
      }),
      onAuthStateChange: () => ({ data: { subscription: { unsubscribe() {} } } }),
      signOut: async () => {},
      mfa: { listFactors: async () => ({ data: { totp: [], all: [] }, error: null }) },
    },
  },
}));

function serve(recipes: SavedItem[], posts: ReturnType<typeof postFixture>[]) {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/u-1/recipes`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/users/me/saved/ids`, () => HttpResponse.json([])),
    http.get(`${BASE}/api/users/me/saved`, () => HttpResponse.json(pageOf(recipes))),
    http.get(`${BASE}/api/users/me/saved-posts`, () => HttpResponse.json(pageOf(posts))),
  );
}

test('saved_hasRecipesAndPostsSections', async () => {
  serve(
    [{ kind: 'recipe', recipe: recipeFixture({ id: 's-1', title: 'Saved Soup' }), stub: null }],
    [postFixture({ id: 'p-3', caption: 'Saved Clip', durationSeconds: 125, hidden: true })],
  );
  renderApp('/me?tab=saved');

  const panel = await screen.findByRole('tabpanel');
  expect(await within(panel).findByRole('heading', { name: 'Recipes' })).toBeInTheDocument();
  expect(within(panel).getByRole('heading', { name: 'Posts' })).toBeInTheDocument();
  expect(await within(panel).findByText('Saved Soup')).toBeInTheDocument();
  const clip = await within(panel).findByRole('link', { name: 'Post: Saved Clip' });
  expect(clip).toHaveAttribute('href', '/posts/p-3');
  expect(within(clip).getByText('2:05')).toBeInTheDocument();
  expect(within(clip).getByText('Hidden')).toBeInTheDocument();
  expectNoEmoji();
});

test('saved_noPostsShowsEmptyNote', async () => {
  serve([], []);
  renderApp('/me?tab=saved');
  expect(await screen.findByText('No saved posts yet.')).toBeInTheDocument();
  expect(screen.getByText(/No saved recipes yet/)).toBeInTheDocument();
});
