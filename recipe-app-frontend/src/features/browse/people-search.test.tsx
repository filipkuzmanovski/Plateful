import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';
import { server } from '@/test/server';
import { renderApp } from '@/test/utils';
import { recipeFixture, pageOf, profileFixture } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';

const BASE = 'http://localhost:8080';
const state = vi.hoisted(() => ({ signedIn: false }));

vi.mock('@/auth/supabaseClient', () => ({
  supabase: {
    auth: {
      getSession: async () => ({
        data: { session: state.signedIn ? { access_token: 'test-token', user: { id: 'u-1', email: 'jane@example.com' } } : null },
      }),
      onAuthStateChange: () => ({ data: { subscription: { unsubscribe() {} } } }),
      signOut: async () => {},
      mfa: { listFactors: async () => ({ data: { totp: [], all: [] }, error: null }) },
    },
  },
}));

function stub(people: unknown[], searched: string[] = []) {
  server.use(
    http.get(`${BASE}/api/recipes`, () => HttpResponse.json(pageOf([recipeFixture()]))),
    http.get(`${BASE}/api/recipes/cuisines`, () => HttpResponse.json([])),
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/search`, ({ request }) => {
      searched.push(new URL(request.url).searchParams.get('q') ?? '');
      return HttpResponse.json(people);
    }),
  );
}

const person = (id: string, username: string, followerCount: number) => ({ id, username, avatarUrl: null, followerCount });

beforeEach(() => {
  state.signedIn = false;
});

test('a search with matches shows a People row of linked profiles with follower counts', async () => {
  const searched: string[] = [];
  stub([person('u-2', 'Filip', 1), person('u-3', 'filipa', 12)], searched);
  renderApp('/?q=fil');

  const row = await screen.findByRole('region', { name: 'People' });
  expect(searched).toEqual(['fil']);
  const first = screen.getByRole('link', { name: /Filip\s*1 follower$/ });
  expect(first).toHaveAttribute('href', '/users/u-2');
  expect(screen.getByRole('link', { name: /filipa\s*12 followers$/ })).toHaveAttribute('href', '/users/u-3');
  expect(row.compareDocumentPosition(await screen.findByText('Bruschetta Pork & Pasta')) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expectNoEmoji();
});

test('my own entry links to /me', async () => {
  state.signedIn = true;
  stub([person('u-1', 'jane_doe', 0), person('u-2', 'jane2', 2)]);
  renderApp('/?q=jane');

  expect(await screen.findByRole('link', { name: /jane_doe\s*0 followers$/ })).toHaveAttribute('href', '/me');
  expect(screen.getByRole('link', { name: /jane2/ })).toHaveAttribute('href', '/users/u-2');
});

test('no matches means no People row, and recipes still show', async () => {
  stub([]);
  renderApp('/?q=zzz');

  expect(await screen.findByText('Bruschetta Pork & Pasta')).toBeInTheDocument();
  expect(screen.queryByRole('region', { name: 'People' })).not.toBeInTheDocument();
});

test('without a query nobody is searched for', async () => {
  const searched: string[] = [];
  stub([person('u-2', 'Filip', 1)], searched);
  renderApp('/');

  expect(await screen.findByText('Bruschetta Pork & Pasta')).toBeInTheDocument();
  expect(searched).toEqual([]);
  expect(screen.queryByRole('region', { name: 'People' })).not.toBeInTheDocument();
});

test('at most eight people are shown', async () => {
  stub(Array.from({ length: 12 }, (_, i) => person(`u-${i + 10}`, `cook${i}`, i)));
  renderApp('/?q=cook');

  await screen.findByRole('region', { name: 'People' });
  expect(screen.getAllByRole('link', { name: /cook\d+/ })).toHaveLength(8);
});

test('a query over 20 characters sends no people search and shows no People row', async () => {
  const searched: string[] = [];
  stub([person('u-2', 'Filip', 1)], searched);
  renderApp(`/?q=${'a'.repeat(21)}`);

  expect(await screen.findByText('Bruschetta Pork & Pasta')).toBeInTheDocument();
  expect(searched).toEqual([]);
  expect(screen.queryByRole('region', { name: 'People' })).not.toBeInTheDocument();
});
