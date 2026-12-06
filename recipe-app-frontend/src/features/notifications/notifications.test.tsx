import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { renderApp, newTestQueryClient } from '@/test/utils';
import { profileFixture } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';
import { notificationKeys, type Notification } from '@/api/notifications';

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

const note = (id: string, over: Partial<Notification> = {}): Notification => ({
  id, type: 'FOLLOW', createdAt: `2026-12-05T10:00:0${id.length}Z`, read: false,
  actor: { id: 'u-2', username: 'ana', avatarUrl: null }, othersCount: 0,
  target: { kind: 'USER', id: 'u-2' }, ...over,
});

function handlers(pages: Record<string, { items: Notification[]; hasMore: boolean }>, reads: string[] = []) {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/notifications`, ({ request }) =>
      HttpResponse.json(pages[new URL(request.url).searchParams.get('page') ?? '0'])),
    http.post(`${BASE}/api/notifications/read`, async ({ request }) => {
      reads.push(((await request.json()) as { upTo: string }).upTo);
      return new HttpResponse(null, { status: 204 });
    }),
  );
}

test('listsItemsWithLinks', async () => {
  handlers({
    '0': {
      hasMore: false,
      items: [
        note('a', { type: 'POST_COMMENT', target: { kind: 'POST', id: 'p-1', commentId: 'c-1', excerpt: 'Yum' } }),
        note('bb', { type: 'RECIPE_LIKE', othersCount: 3, target: { kind: 'RECIPE', id: 'r-1', title: 'Soup' } }),
      ],
    },
  });
  renderApp('/notifications');
  expect(await screen.findByRole('heading', { name: 'Notifications' })).toBeInTheDocument();
  const comment = await screen.findByRole('link', { name: /@ana commented on your post: Yum/ });
  expect(comment).toHaveAttribute('href', '/posts/p-1?comment=c-1');
  expect(screen.getByRole('link', { name: /@ana and 3 others liked your recipe Soup/ })).toHaveAttribute('href', '/recipes/r-1');
  expectNoEmoji();
});

test('marksReadOnce', async () => {
  const reads: string[] = [];
  const first = note('a');
  handlers({ '0': { hasMore: true, items: [first, note('bb')] }, '1': { hasMore: false, items: [note('ccc')] } }, reads);
  const qc = newTestQueryClient();
  renderApp('/notifications', qc);
  await screen.findAllByText('@ana followed you');
  await waitFor(() => expect(reads).toEqual([first.createdAt]));
  await waitFor(() => expect(qc.getQueryData(notificationKeys.unread)).toBe(0));
  expect(screen.getAllByTestId('unread-dot')).toHaveLength(2);
  await userEvent.click(screen.getByRole('button', { name: 'Load more' }));
  await waitFor(() => expect(screen.getAllByText('@ana followed you')).toHaveLength(3));
  expect(reads).toHaveLength(1);
});

test('loadMoreFetchesPage1 and de-duplicates a repeated row', async () => {
  handlers({
    '0': { hasMore: true, items: [note('a'), note('bb')] },
    '1': { hasMore: false, items: [note('bb'), note('ccc')] },
  });
  renderApp('/notifications');
  await userEvent.click(await screen.findByRole('button', { name: 'Load more' }));
  await waitFor(() => expect(screen.getAllByText('@ana followed you')).toHaveLength(3));
  expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
});

test('emptyState', async () => {
  const reads: string[] = [];
  handlers({ '0': { hasMore: false, items: [] } }, reads);
  renderApp('/notifications');
  expect(await screen.findByText(/Nothing yet\. When people follow you or like, rate or comment on your posts and recipes, it shows up here\./)).toBeInTheDocument();
  expect(reads).toHaveLength(0);
  expectNoEmoji();
});

test('errorRetry', async () => {
  let fail = true;
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/notifications`, () =>
      fail ? new HttpResponse(null, { status: 500 }) : HttpResponse.json({ items: [note('a')], hasMore: false })),
    http.post(`${BASE}/api/notifications/read`, () => new HttpResponse(null, { status: 204 })),
  );
  renderApp('/notifications');
  expect(await screen.findByText("Couldn't load your notifications.")).toBeInTheDocument();
  fail = false;
  await userEvent.click(screen.getByRole('button', { name: 'Retry' }));
  expect(await screen.findByText('@ana followed you')).toBeInTheDocument();
});

test('unreadDotOnlyOnUnread', async () => {
  handlers({ '0': { hasMore: false, items: [note('a'), note('bb', { read: true })] } });
  renderApp('/notifications');
  await screen.findAllByText('@ana followed you');
  expect(screen.getAllByTestId('unread-dot')).toHaveLength(1);
  expect(screen.getByTestId('unread-dot')).toHaveAttribute('aria-hidden', 'true');
  expect(screen.getAllByText('Unread:')).toHaveLength(1);
});

test('a revisit marks read from the new first item, not the cached one', async () => {
  const reads: string[] = [];
  const old = note('a', { createdAt: '2026-12-05T10:00:00Z' });
  const newer = note('bb', { createdAt: '2026-12-06T09:00:00Z' });
  handlers({ '0': { hasMore: false, items: [old] } }, reads);
  const qc = newTestQueryClient();
  const first = renderApp('/notifications', qc);
  await screen.findByText('@ana followed you');
  await waitFor(() => expect(reads).toEqual([old.createdAt]));
  first.unmount();

  handlers({ '0': { hasMore: false, items: [newer, old] } }, reads);
  renderApp('/notifications', qc);
  await waitFor(() => expect(screen.getAllByText('@ana followed you')).toHaveLength(2));
  await waitFor(() => expect(reads).toEqual([old.createdAt, newer.createdAt]));
  await waitFor(() => expect(qc.getQueryData(notificationKeys.unread)).toBe(0));
  expect(reads).toHaveLength(2);
});
