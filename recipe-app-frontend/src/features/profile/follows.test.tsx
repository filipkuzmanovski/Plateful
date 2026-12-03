import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { renderApp } from '@/test/utils';
import { profileFixture, pageOf } from '@/test/fixtures';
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

const bob = (over = {}) => ({
  id: 'u-2', username: 'bob_smith', avatarUrl: null,
  followerCount: 3, followingCount: 5, followedByMe: false, blockedByMe: false, ...over,
});

function baseHandlers(profile: object = bob()) {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/u-2`, () => HttpResponse.json(profile)),
    http.get(`${BASE}/api/users/u-2/recipes`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/users/u-2/posts`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
  );
}

test('public profile header shows the counts', async () => {
  baseHandlers();
  renderApp('/users/u-2');
  expect(await screen.findByText('3 followers · 5 following')).toBeInTheDocument();
  expectNoEmoji();
});

test('Follow becomes Following, bumps the count, and shows Unfollow on hover', async () => {
  baseHandlers();
  let put = 0;
  server.use(http.put(`${BASE}/api/users/u-2/follow`, () => { put += 1; return new HttpResponse(null, { status: 204 }); }));
  renderApp('/users/u-2');
  await userEvent.click(await screen.findByRole('button', { name: 'Follow' }));
  const following = await screen.findByRole('button', { name: 'Following' });
  expect(put).toBe(1);
  expect(screen.getByText('4 followers · 5 following')).toBeInTheDocument();
  await userEvent.hover(following);
  expect(screen.getByRole('button', { name: 'Unfollow' })).toBeInTheDocument();
});

test('a failed follow rolls back and explains a daily limit', async () => {
  baseHandlers();
  server.use(
    http.put(`${BASE}/api/users/u-2/follow`, () =>
      HttpResponse.json({ code: 'follow_limit', detail: 'x' }, { status: 429 }),
    ),
  );
  renderApp('/users/u-2');
  await userEvent.click(await screen.findByRole('button', { name: 'Follow' }));
  expect(await screen.findByText(/following a lot of people today/i)).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Follow' })).toBeInTheDocument();
  expect(screen.getByText('3 followers · 5 following')).toBeInTheDocument();
});

test('the More menu has Report and Block; blocking shows the stub and Unblock restores the page', async () => {
  baseHandlers();
  let blocked = false;
  server.use(
    http.get(`${BASE}/api/users/u-2`, () =>
      HttpResponse.json(blocked ? bob({ blockedByMe: true, followerCount: 0, followingCount: 0 }) : bob()),
    ),
    http.put(`${BASE}/api/users/u-2/block`, () => { blocked = true; return new HttpResponse(null, { status: 204 }); }),
    http.delete(`${BASE}/api/users/u-2/block`, () => { blocked = false; return new HttpResponse(null, { status: 204 }); }),
  );
  renderApp('/users/u-2');
  await userEvent.click(await screen.findByRole('button', { name: 'More' }));
  expect(screen.getByRole('button', { name: /Report/ })).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Block @bob_smith' }));
  const dialog = await screen.findByRole('dialog');
  expect(within(dialog).getByText('Block @bob_smith?')).toBeInTheDocument();
  expect(
    within(dialog).getByText("They won't be able to see your posts, comments or profile, and you won't see theirs. They won't be told."),
  ).toBeInTheDocument();
  await userEvent.click(within(dialog).getByRole('button', { name: 'Block' }));
  expect(await screen.findByText('You blocked @bob_smith.')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Unblock' }));
  expect(await screen.findByRole('heading', { name: '@bob_smith' })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Follow' })).toBeInTheDocument();
});

test('reporting a profile sends the userId target', async () => {
  baseHandlers();
  let body: unknown = null;
  server.use(http.post(`${BASE}/api/reports`, async ({ request }) => { body = await request.json(); return new HttpResponse(null, { status: 204 }); }));
  renderApp('/users/u-2');
  await userEvent.click(await screen.findByRole('button', { name: 'More' }));
  await userEvent.click(screen.getByRole('button', { name: /Report/ }));
  await userEvent.click(await screen.findByLabelText('Spam'));
  await userEvent.click(screen.getByRole('button', { name: 'Send report' }));
  expect(await screen.findByText('Thanks. An admin will take a look.')).toBeInTheDocument();
  expect(body).toEqual({ userId: 'u-2', reason: 'spam', note: null });
});

test('an already reported profile says so', async () => {
  baseHandlers();
  server.use(http.post(`${BASE}/api/reports`, () => HttpResponse.json({ code: 'already_reported', detail: 'x' }, { status: 409 })));
  renderApp('/users/u-2');
  await userEvent.click(await screen.findByRole('button', { name: 'More' }));
  await userEvent.click(screen.getByRole('button', { name: /Report/ }));
  await userEvent.click(await screen.findByLabelText('Spam'));
  await userEvent.click(screen.getByRole('button', { name: 'Send report' }));
  expect(await screen.findByText("You've already reported this.")).toBeInTheDocument();
});

test('a profile that 404s shows the not-found page', async () => {
  baseHandlers();
  server.use(http.get(`${BASE}/api/users/u-2`, () => HttpResponse.json({ detail: 'nope' }, { status: 404 })));
  renderApp('/users/u-2');
  expect(await screen.findByText('User not found.')).toBeInTheDocument();
});

test('my own profile has no Follow button or More menu', async () => {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/u-1`, () => HttpResponse.json(bob({ id: 'u-1', username: 'jane_doe' }))),
    http.get(`${BASE}/api/users/u-1/recipes`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/users/u-1/posts`, () => HttpResponse.json(pageOf([]))),
  );
  renderApp('/users/u-1');
  await screen.findByRole('heading', { name: '@jane_doe' });
  expect(screen.queryByRole('button', { name: 'Follow' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'More' })).not.toBeInTheDocument();
});

test('my profile links the counts and shows my name privately', async () => {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/u-1`, () => HttpResponse.json(bob({ id: 'u-1', username: 'jane_doe' }))),
    http.get(`${BASE}/api/users/u-1/recipes`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/users/u-1/posts`, () => HttpResponse.json(pageOf([]))),
  );
  renderApp('/me');
  expect(await screen.findByRole('link', { name: '3 followers' })).toHaveAttribute('href', '/me/followers');
  expect(screen.getByRole('link', { name: '5 following' })).toHaveAttribute('href', '/me/following');
  expect(screen.getByText('Jane Doe')).toBeInTheDocument();
  expect(screen.getByText('Only you can see your name.')).toBeInTheDocument();
  expectNoEmoji();
});

test('the following page lists people, Unfollow removes the row', async () => {
  let deleted = 0;
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/me/following`, () =>
      HttpResponse.json(pageOf([{ id: 'u-2', username: 'bob_smith', avatarUrl: null }, { id: 'u-3', username: 'cara', avatarUrl: null }])),
    ),
    http.delete(`${BASE}/api/users/u-2/follow`, () => { deleted += 1; return new HttpResponse(null, { status: 204 }); }),
  );
  renderApp('/me/following');
  expect(await screen.findByRole('link', { name: '@bob_smith' })).toHaveAttribute('href', '/users/u-2');
  await userEvent.click(screen.getByRole('button', { name: 'Unfollow @bob_smith' }));
  await vi.waitFor(() => expect(screen.queryByText('@bob_smith')).not.toBeInTheDocument());
  expect(deleted).toBe(1);
  expect(screen.getByText('@cara')).toBeInTheDocument();
  expectNoEmoji();
});

test('the followers page pages with Load more', async () => {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/users/me/followers`, ({ request }) => {
      const p = Number(new URL(request.url).searchParams.get('page') ?? 0);
      const row = p === 0 ? { id: 'u-2', username: 'bob_smith', avatarUrl: null } : { id: 'u-3', username: 'cara', avatarUrl: null };
      return HttpResponse.json(pageOf([row], { number: p, totalPages: 2, size: 20 }));
    }),
  );
  renderApp('/me/followers');
  expect(await screen.findByText('@bob_smith')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /Unfollow/ })).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Load more' }));
  expect(await screen.findByText('@cara')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
});
