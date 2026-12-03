import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { renderApp } from '@/test/utils';
import { recipeFixture, postFixture, profileFixture, pageOf } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';

const BASE = 'http://localhost:8080';

vi.mock('@/auth/supabaseClient', () => ({
  supabase: {
    auth: {
      getSession: async () => ({
        data: { session: { access_token: 'test-token', user: { id: 'u-1', email: 'jane@example.com' } } },
      }),
      onAuthStateChange: () => ({ data: { subscription: { unsubscribe() {} } } }),
      signOut: async () => {},
      mfa: { listFactors: async () => ({ data: { totp: [], all: [] }, error: null }) },
    },
  },
}));

test('public profile shows the user name and their recipes', async () => {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/u-2`, () =>
      HttpResponse.json({ id: 'u-2', username: 'bob_smith', avatarUrl: null }),
    ),
    http.get(`${BASE}/api/users/u-2/recipes`, () =>
      HttpResponse.json(pageOf([recipeFixture({ title: 'Bob Burgers' })])),
    ),
  );
  renderApp('/users/u-2');
  expect(await screen.findByRole('heading', { name: '@bob_smith' })).toBeInTheDocument();
  expect(await screen.findByText('Bob Burgers')).toBeInTheDocument();
  expectNoEmoji();
});

test('my profile edits names via PUT', async () => {
  let putBody: unknown = null;
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/u-1/recipes`, () => HttpResponse.json(pageOf([]))),
    http.put(`${BASE}/api/users/me`, async ({ request }) => {
      putBody = await request.json();
      return HttpResponse.json({ ...profileFixture, firstName: 'Janet' });
    }),
  );
  renderApp('/me');
  expect(await screen.findByText('Jane Doe')).toBeInTheDocument(); // the real name line, before saving
  await userEvent.click(screen.getByRole('button', { name: 'Edit profile' }));
  const first = await screen.findByLabelText(/first name/i);
  await userEvent.clear(first);
  await userEvent.type(first, 'Janet');
  await userEvent.click(screen.getByRole('button', { name: /save profile/i }));
  await vi.waitFor(() => expect(putBody).toEqual({ firstName: 'Janet', lastName: 'Doe', username: 'jane_doe' }));
  expect(await screen.findByText('Janet Doe')).toBeInTheDocument(); // the real name line under the username updates
  expect(screen.queryByText('Jane Doe')).not.toBeInTheDocument();
});

test('publicProfile_showsPosts', async () => {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/u-2`, () => HttpResponse.json({ id: 'u-2', username: 'bob_smith', avatarUrl: null })),
    http.get(`${BASE}/api/users/u-2/recipes`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/users/u-2/posts`, () =>
      HttpResponse.json(pageOf([postFixture({ id: 'p-5', caption: 'Bob Bakes', authorId: 'u-2', durationSeconds: 42 })])),
    ),
  );
  renderApp('/users/u-2');
  expect(await screen.findByRole('heading', { name: 'Posts' })).toBeInTheDocument();
  const link = await screen.findByRole('link', { name: 'Post: Bob Bakes' });
  expect(link).toHaveAttribute('href', '/posts/p-5');
  expect(screen.getByText('0:42')).toBeInTheDocument();
  expectNoEmoji();
});
