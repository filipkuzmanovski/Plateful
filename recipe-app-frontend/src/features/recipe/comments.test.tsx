import type { UserDisplay } from '@/lib/types';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { renderApp } from '@/test/utils';
import { recipeFixture, profileFixture, commentFixture, pageOf } from '@/test/fixtures';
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
    },
  },
}));

const otherUser: UserDisplay = { id: 'u-2', username: 'bob_smith', avatarUrl: null };

function stubPage({
  comments = [commentFixture()],
  recipeUser = null as typeof otherUser | null,
  myReactions = {} as Record<string, boolean>,
} = {}) {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/recipes/r-1`, () => HttpResponse.json(recipeFixture({ user: recipeUser }))),
    http.get(`${BASE}/api/recipes/r-1/ratings/me`, () =>
      HttpResponse.json({ status: 404, detail: 'none' }, { status: 404 }),
    ),
    http.get(`${BASE}/api/recipes/r-1/comments`, () => HttpResponse.json(pageOf(comments))),
    http.get(`${BASE}/api/recipes/r-1/comments/reactions/me`, () => HttpResponse.json(myReactions)),
  );
}

test('posts a comment', async () => {
  stubPage();
  let posted: unknown = null;
  server.use(
    http.post(`${BASE}/api/recipes/r-1/comments`, async ({ request }) => {
      posted = await request.json();
      return HttpResponse.json(commentFixture({ id: 'c-2', body: 'Yum' }), { status: 201 });
    }),
  );
  renderApp('/recipes/r-1');
  await userEvent.type(await screen.findByPlaceholderText(/add a comment/i), 'Yum');
  await userEvent.click(screen.getByRole('button', { name: /post/i }));
  await vi.waitFor(() => expect(posted).toEqual({ body: 'Yum' }));
});

test('reaction thumb PUTs then toggles off with DELETE', async () => {
  stubPage();
  const calls: string[] = [];
  server.use(
    http.put(`${BASE}/api/comments/c-1/reactions/me`, () => {
      calls.push('put');
      return new HttpResponse(null, { status: 204 });
    }),
    http.delete(`${BASE}/api/comments/c-1/reactions/me`, () => {
      calls.push('delete');
      return new HttpResponse(null, { status: 204 });
    }),
  );
  renderApp('/recipes/r-1');
  const likeBtn = await screen.findByRole('button', { name: /^like comment$/i });
  expectNoEmoji();
  await userEvent.click(likeBtn);
  await vi.waitFor(() => expect(calls).toEqual(['put']));
  await userEvent.click(likeBtn);
  await vi.waitFor(() => expect(calls).toEqual(['put', 'delete']));
});

test('a reaction saved earlier is highlighted on return, and clicking it removes it', async () => {
  stubPage({ myReactions: { 'c-1': true } });
  const calls: string[] = [];
  server.use(
    http.put(`${BASE}/api/comments/c-1/reactions/me`, () => {
      calls.push('put');
      return new HttpResponse(null, { status: 204 });
    }),
    http.delete(`${BASE}/api/comments/c-1/reactions/me`, () => {
      calls.push('delete');
      return new HttpResponse(null, { status: 204 });
    }),
  );
  renderApp('/recipes/r-1');
  const likeBtn = await screen.findByRole('button', { name: /^like comment$/i });
  await vi.waitFor(() => expect(likeBtn).toHaveAttribute('aria-pressed', 'true'));
  expect(screen.getByRole('button', { name: /^dislike comment$/i })).toHaveAttribute('aria-pressed', 'false');
  await userEvent.click(likeBtn);
  await vi.waitFor(() => expect(calls).toEqual(['delete']));
  await vi.waitFor(() => expect(likeBtn).toHaveAttribute('aria-pressed', 'false'));
});

test('own comment shows Edit and Delete; delete goes through the confirm dialog', async () => {
  stubPage({ comments: [commentFixture({ user: profileFixture })] });
  let deleted = false;
  server.use(
    http.delete(`${BASE}/api/comments/c-1`, () => {
      deleted = true;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  renderApp('/recipes/r-1');
  const comment = await screen.findByText('Delicious!');
  const item = comment.closest('li')!;
  await userEvent.click(within(item).getByRole('button', { name: /delete/i }));
  await userEvent.click(await screen.findByRole('button', { name: /confirm/i }));
  await vi.waitFor(() => expect(deleted).toBe(true));
});

test("someone else's comment shows no Edit, and Delete only when I own the recipe", async () => {
  // I (u-1) own the recipe; comment is by u-2 → Delete visible (moderation), Edit not.
  stubPage({
    comments: [commentFixture({ user: otherUser })],
    recipeUser: { ...profileFixture },
  });
  renderApp('/recipes/r-1');
  const comment = await screen.findByText('Delicious!');
  const item = comment.closest('li')!;
  expect(within(item).queryByRole('button', { name: /edit/i })).not.toBeInTheDocument();
  expect(within(item).getByRole('button', { name: /delete/i })).toBeInTheDocument();
});

test("a comment by someone in a block with me, on my own recipe: Delete stays, no Like, Dislike or Report", async () => {
  stubPage({
    comments: [
      commentFixture({ id: 'c-1', user: otherUser, body: 'From a blocked person', authorInBlock: true }),
      commentFixture({ id: 'c-2', user: otherUser, body: 'From anyone else' }),
    ],
    recipeUser: { ...profileFixture },
  });
  renderApp('/recipes/r-1');
  const blocked = (await screen.findByText('From a blocked person')).closest('li')!;
  const normal = (await screen.findByText('From anyone else')).closest('li')!;
  expect(within(blocked).getByRole('button', { name: /delete/i })).toBeInTheDocument();
  expect(within(blocked).queryByRole('button', { name: /^like comment$/i })).not.toBeInTheDocument();
  expect(within(blocked).queryByRole('button', { name: /^dislike comment$/i })).not.toBeInTheDocument();
  expect(within(blocked).queryByRole('button', { name: /report/i })).not.toBeInTheDocument();
  // Their profile would answer "not found", so the name is not a link.
  expect(within(blocked).queryByRole('link')).not.toBeInTheDocument();
  expect(within(normal).getAllByRole('link')[0]).toHaveAttribute('href', `/users/${otherUser.id}`);
  // Control: the same comment without the flag keeps all three.
  expect(within(normal).getByRole('button', { name: /^like comment$/i })).toBeInTheDocument();
  expect(within(normal).getByRole('button', { name: /^dislike comment$/i })).toBeInTheDocument();
  expect(within(normal).getByRole('button', { name: /report/i })).toBeInTheDocument();
  expectNoEmoji();
});

test('my hidden comment shows no Edit and no reactions, but still Delete', async () => {
  stubPage({ comments: [commentFixture({ hidden: true })] });
  renderApp('/recipes/r-1');
  const item = (await screen.findByText('Delicious!')).closest('li')!;
  expect(within(item).queryByRole('button', { name: /edit/i })).not.toBeInTheDocument();
  expect(within(item).queryByRole('button', { name: /^like comment$/i })).not.toBeInTheDocument();
  expect(within(item).queryByRole('button', { name: /^dislike comment$/i })).not.toBeInTheDocument();
  expect(within(item).getByRole('button', { name: /delete/i })).toBeInTheDocument();
});

test('my normal comment keeps Edit, Delete and the reaction buttons', async () => {
  stubPage();
  renderApp('/recipes/r-1');
  const item = (await screen.findByText('Delicious!')).closest('li')!;
  expect(within(item).getByRole('button', { name: /edit/i })).toBeInTheDocument();
  expect(within(item).getByRole('button', { name: /delete/i })).toBeInTheDocument();
  expect(within(item).getByRole('button', { name: /^like comment$/i })).toBeInTheDocument();
  expect(within(item).getByRole('button', { name: /^dislike comment$/i })).toBeInTheDocument();
});

test('a failed reaction shows the server error in a toast', async () => {
  stubPage();
  server.use(
    http.put(`${BASE}/api/comments/c-1/reactions/me`, () =>
      HttpResponse.json({ status: 404, detail: 'Comment with id c-1 not found' }, { status: 404 }),
    ),
  );
  renderApp('/recipes/r-1');
  await userEvent.click(await screen.findByRole('button', { name: /^like comment$/i }));
  expect(await screen.findByText('Comment with id c-1 not found')).toBeInTheDocument();
});

test('recipe credit and comments show usernames and never a real name', async () => {
  const withNames = { ...otherUser, firstName: 'Realfirst', lastName: 'Reallast' };
  stubPage({ recipeUser: otherUser, comments: [commentFixture({ id: 'c-9', user: withNames, body: 'Nice one' })] });
  renderApp('/recipes/r-1');
  expect(await screen.findByRole('link', { name: 'by @bob_smith' })).toHaveAttribute('href', '/users/u-2');
  expect(await screen.findByText('Nice one')).toBeInTheDocument();
  expect(screen.getAllByText('@bob_smith').length).toBeGreaterThan(0);
  expect(document.body.textContent).not.toMatch(/Realfirst|Reallast/);
});

test('a comment author opens their profile: others at /users/:id, my own at /me', async () => {
  const bob = commentFixture({ id: 'c-2', user: otherUser, body: 'From Bob' });
  const anon = commentFixture({ id: 'c-3', user: { id: 'u-3', username: null, avatarUrl: null }, body: 'From nobody' });
  stubPage({ comments: [commentFixture(), bob, anon] });
  server.use(
    http.get(`${BASE}/api/users/u-2`, () => HttpResponse.json(otherUser)),
    http.get(`${BASE}/api/users/u-2/recipes`, () => HttpResponse.json(pageOf([]))),
  );
  renderApp('/recipes/r-1');
  const mine = await screen.findByRole('link', { name: '@jane_doe' });
  expect(mine).toHaveAttribute('href', '/me');
  expect(screen.getByRole('link', { name: 'Plateful cook' })).toHaveAttribute('href', '/users/u-3');
  await userEvent.click(screen.getByRole('link', { name: '@bob_smith' }));
  expect(await screen.findByRole('heading', { name: '@bob_smith' })).toBeInTheDocument();
  expectNoEmoji();
});

function stubTwoPages() {
  stubPage();
  const asked: string[] = [];
  server.use(
    http.get(`${BASE}/api/recipes/r-1/comments`, ({ request }) => {
      const n = Number(new URL(request.url).searchParams.get('page') ?? 0);
      asked.push(String(n));
      const content = n === 0 ? [commentFixture({ id: 'c-1', body: 'First page' })] : [commentFixture({ id: 'c-20', body: 'Second page' })];
      return HttpResponse.json(pageOf(content, { number: n, totalPages: 2 }));
    }),
  );
  return asked;
}

test('a comment link loads the page holding the comment and highlights it', async () => {
  const asked = stubTwoPages();
  const scrolled: string[] = [];
  vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(function (this: Element) {
    scrolled.push(this.id);
  });
  renderApp('/recipes/r-1?comment=c-20');
  const text = await screen.findByText('Second page');
  const item = text.closest('li')!;
  expect(item).toHaveAttribute('id', 'comment-c-20');
  await vi.waitFor(() => expect(item).toHaveAttribute('data-highlighted', 'true'));
  expect(asked).toEqual(['0', '1']);
  expect(scrolled).toContain('comment-c-20');
});

test('a comment link to an unknown comment leaves the page as usual', async () => {
  const asked = stubTwoPages();
  renderApp('/recipes/r-1?comment=c-404');
  await vi.waitFor(() => expect(asked).toEqual(['0', '1']));
  expect(await screen.findByText('First page')).toBeInTheDocument();
  expect(screen.queryByText('Second page')).not.toBeInTheDocument();
  expect(screen.queryByText("Couldn't load comments.")).not.toBeInTheDocument();
  expect(document.querySelector('[data-highlighted]')).toBeNull();
});

test('the highlight is removed after two seconds', async () => {
  stubTwoPages();
  vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(() => {});
  renderApp('/recipes/r-1?comment=c-20');
  const item = (await screen.findByText('Second page')).closest('li')!;
  await vi.waitFor(() => expect(item).toHaveAttribute('data-highlighted', 'true'));
  // The highlight timer is a real 2 s one, started when the comment was found.
  await vi.waitFor(() => expect(item).not.toHaveAttribute('data-highlighted'), { timeout: 4000 });
});
