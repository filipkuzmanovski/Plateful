import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { newTestQueryClient, renderApp } from '@/test/utils';
import { pageOf, profileFixture } from '@/test/fixtures';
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

const recipeItem = {
  kind: 'recipe',
  id: 'r-1',
  recipeId: 'r-1',
  text: 'Lemon Cake',
  authorName: 'Sam Baker',
  postedAt: '2026-11-01T10:00:00Z',
  openCount: 3,
  hidden: true,
  reports: [
    { reason: 'spam', note: 'Looks like an advert', createdAt: '2026-11-02T10:00:00Z' },
    { reason: 'not_food', note: null, createdAt: '2026-11-03T10:00:00Z' },
    { reason: 'other', note: null, createdAt: '2026-11-04T10:00:00Z' },
  ],
};
const commentItem = {
  kind: 'comment',
  id: 'c-9',
  recipeId: 'r-7',
  text: 'This comment is rude and long enough to be read in full.',
  authorName: null,
  postedAt: '2026-11-01T10:00:00Z',
  openCount: 1,
  hidden: false,
  reports: [{ reason: 'offensive', note: 'Insulting', createdAt: '2026-11-02T10:00:00Z' }],
};

function serve(items: unknown[], count = items.length) {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json({ ...profileFixture, isAdmin: true })),
    http.get(`${BASE}/api/recipes`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/admin/reports/count`, () => HttpResponse.json({ count })),
    http.get(`${BASE}/api/admin/reports`, () => HttpResponse.json(pageOf(items))),
  );
}

test('entriesShowKindTextAuthorCountHiddenAndReasons', async () => {
  serve([recipeItem, commentItem]);
  renderApp('/admin/reports');

  const recipe = (await screen.findByRole('heading', { name: 'Lemon Cake' })).closest('article')!;
  expect(within(recipe).getByText('Recipe')).toBeInTheDocument();
  expect(within(recipe).getByText(/Sam Baker/)).toBeInTheDocument();
  expect(within(recipe).getByText('Reported by 3 people')).toBeInTheDocument();
  expect(within(recipe).getByText('Hidden')).toBeInTheDocument();
  expect(within(recipe).getByText('Spam')).toBeInTheDocument();
  expect(within(recipe).getByText('Looks like an advert')).toBeInTheDocument();
  expect(within(recipe).getByText('Not food related')).toBeInTheDocument();
  expect(within(recipe).getByText('Other')).toBeInTheDocument();

  const comment = screen.getByText(commentItem.text).closest('article')!;
  expect(within(comment).getByText('Comment')).toBeInTheDocument();
  expect(within(comment).getByText(/Imported recipe/)).toBeInTheDocument();
  expect(within(comment).getByText('Reported by 1 person')).toBeInTheDocument();
  expect(within(comment).queryByText('Hidden')).not.toBeInTheDocument();
  expect(within(comment).getByText('Offensive or hateful')).toBeInTheDocument();
  expect(within(comment).getByText('Insulting')).toBeInTheDocument();
  expectNoEmoji();
});

test('openLinksToTheRecipe', async () => {
  serve([commentItem]);
  renderApp('/admin/reports');
  expect(await screen.findByRole('link', { name: 'Open' })).toHaveAttribute('href', '/recipes/r-7?comment=c-9');
});

test('openOnACommentLinksToItsPageWithTheCommentId', async () => {
  serve([
    commentItem,
    { ...commentItem, id: 'c-10', recipeId: null, postId: 'p-3', text: 'A post comment to read.' },
  ]);
  renderApp('/admin/reports');
  const recipeComment = (await screen.findByText(commentItem.text)).closest('article')!;
  expect(within(recipeComment).getByRole('link', { name: 'Open' })).toHaveAttribute('href', '/recipes/r-7?comment=c-9');
  const postComment = screen.getByText('A post comment to read.').closest('article')!;
  expect(within(postComment).getByRole('link', { name: 'Open' })).toHaveAttribute('href', '/posts/p-3?comment=c-10');
});

test('dismissConfirmsPostsAndRemovesTheEntry', async () => {
  serve([recipeItem, commentItem]);
  let dismissed = false;
  server.use(
    http.post(`${BASE}/api/admin/reports/recipes/r-1/dismiss`, () => {
      dismissed = true;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  const queryClient = newTestQueryClient();
  const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
  renderApp('/admin/reports', queryClient);
  const article = (await screen.findByRole('heading', { name: 'Lemon Cake' })).closest('article')!;
  await userEvent.click(within(article).getByRole('button', { name: 'Dismiss' }));
  const dialog = await screen.findByRole('dialog');
  expect(within(dialog).getByText('Dismiss these reports?')).toBeInTheDocument();
  expect(within(dialog).getByText('The item will show again.')).toBeInTheDocument();
  expect(dismissed).toBe(false);
  serve([commentItem]);
  await userEvent.click(within(dialog).getByRole('button', { name: 'Dismiss' }));
  await waitFor(() => expect(screen.queryByRole('heading', { name: 'Lemon Cake' })).not.toBeInTheDocument());
  expect(dismissed).toBe(true);
  expect(invalidate).toHaveBeenCalledWith({ queryKey: ['recipe'] });
  expect(invalidate).toHaveBeenCalledWith({ queryKey: ['recipes'] });
  expect(screen.getByText(commentItem.text)).toBeInTheDocument();
});

test('cancellingTheDismissConfirmKeepsTheEntry', async () => {
  serve([commentItem]);
  renderApp('/admin/reports');
  await userEvent.click(await screen.findByRole('button', { name: 'Dismiss' }));
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Cancel' }));
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(screen.getByText(commentItem.text)).toBeInTheDocument();
});

test('removeAsksForAReasonAndRemovesTheEntry', async () => {
  serve([commentItem]);
  let body: unknown;
  server.use(
    http.post(`${BASE}/api/admin/comments/c-9/remove`, async ({ request }) => {
      body = await request.json();
      return new HttpResponse(null, { status: 204 });
    }),
  );
  renderApp('/admin/reports');
  await userEvent.click(await screen.findByRole('button', { name: 'Remove' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.type(within(dialog).getByLabelText('Reason'), 'Abusive');
  serve([]);
  await userEvent.click(within(dialog).getByRole('button', { name: 'Remove comment' }));
  await waitFor(() => expect(screen.queryByText(commentItem.text)).not.toBeInTheDocument());
  expect(body).toEqual({ reason: 'Abusive' });
  expect(await screen.findByText('No open reports.')).toBeInTheDocument();
});

test.each([404, 409])('a %i on dismiss says it was already handled and refetches', async (status) => {
  serve([commentItem]);
  let lists = 0;
  server.use(
    http.get(`${BASE}/api/admin/reports`, () => {
      lists++;
      return HttpResponse.json(pageOf(lists === 1 ? [commentItem] : []));
    }),
    http.post(`${BASE}/api/admin/reports/comments/c-9/dismiss`, () =>
      HttpResponse.json({ status, code: status === 409 ? 'already_handled' : 'not_found', detail: 'gone' }, { status }),
    ),
  );
  renderApp('/admin/reports');
  await userEvent.click(await screen.findByRole('button', { name: 'Dismiss' }));
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Dismiss' }));
  expect(await screen.findByText('This was already handled.')).toBeInTheDocument();
  await waitFor(() => expect(lists).toBe(2));
  await waitFor(() => expect(screen.queryByText(commentItem.text)).not.toBeInTheDocument());
});

test('emptyStateReadsNoOpenReports', async () => {
  serve([]);
  renderApp('/admin/reports');
  expect(await screen.findByText('No open reports.')).toBeInTheDocument();
});

test('theHeaderShowsReportsWithTheCount', async () => {
  serve([recipeItem], 4);
  renderApp('/admin/reports');
  const link = await screen.findByRole('link', { name: 'Reports, 4 open' });
  expect(link).toHaveAttribute('href', '/admin/reports');
  expect(within(link).getByText('4')).toBeInTheDocument();
});

const postItem = {
  kind: 'post',
  id: 'p-4',
  recipeId: null,
  postId: 'p-4',
  text: 'Crispy dumplings at home',
  posterUrl: 'http://localhost:54321/poster-p4.jpg',
  authorName: 'Dana Cook',
  postedAt: '2026-11-05T10:00:00Z',
  openCount: 2,
  hidden: true,
  reports: [
    { reason: 'spam', note: null, createdAt: '2026-11-06T10:00:00Z' },
    { reason: 'other', note: 'Not mine', createdAt: '2026-11-07T10:00:00Z' },
  ],
};
const postCommentItem = { ...commentItem, id: 'c-11', recipeId: null, postId: 'p-8', text: 'Rude remark on a post' };

test('reportsQueue_postEntry_openDismissRemove', async () => {
  serve([postItem]);
  let dismissed = false;
  let removeBody: unknown;
  server.use(
    http.post(`${BASE}/api/admin/reports/posts/p-4/dismiss`, () => {
      dismissed = true;
      return new HttpResponse(null, { status: 204 });
    }),
    http.post(`${BASE}/api/admin/posts/p-4/remove`, async ({ request }) => {
      removeBody = await request.json();
      return new HttpResponse(null, { status: 204 });
    }),
  );
  renderApp('/admin/reports');

  const article = (await screen.findByText('Crispy dumplings at home')).closest('article')!;
  expect(within(article).getByText('Post')).toBeInTheDocument();
  expect(within(article).getByText('Hidden')).toBeInTheDocument();
  expect(within(article).getByText(/Dana Cook/)).toBeInTheDocument();
  expect(article.querySelector('img')).toHaveAttribute('src', postItem.posterUrl);
  expect(within(article).getByRole('link', { name: 'Open' })).toHaveAttribute('href', '/posts/p-4');

  await userEvent.click(within(article).getByRole('button', { name: 'Dismiss' }));
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Dismiss' }));
  await waitFor(() => expect(dismissed).toBe(true));
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());

  await userEvent.click(await screen.findByRole('button', { name: 'Remove' }));
  const dialog = await screen.findByRole('dialog');
  expect(within(dialog).getByText('Remove this post?')).toBeInTheDocument();
  expect(within(dialog).getByText('The author will get an email with your reason.')).toBeInTheDocument();
  await userEvent.type(within(dialog).getByLabelText('Reason'), 'Spam video');
  serve([]);
  await userEvent.click(within(dialog).getByRole('button', { name: 'Remove post' }));
  await waitFor(() => expect(removeBody).toEqual({ reason: 'Spam video' }));
  expect(await screen.findByText('No open reports.')).toBeInTheDocument();
  expectNoEmoji();
});

test('reportsQueue_postComment_opensPost', async () => {
  serve([postCommentItem]);
  renderApp('/admin/reports');
  const article = (await screen.findByText('Rude remark on a post')).closest('article')!;
  expect(within(article).getByText('Comment')).toBeInTheDocument();
  expect(within(article).getByRole('link', { name: 'Open' })).toHaveAttribute('href', '/posts/p-8?comment=c-11');
});

const profileItem = {
  kind: 'profile',
  id: 'u-5',
  recipeId: null,
  postId: null,
  text: null,
  posterUrl: null,
  authorName: 'Pat Real',
  authorUsername: 'newname',
  postedAt: '2026-11-05T10:00:00Z',
  openCount: 1,
  hidden: false,
  username: 'newname',
  avatarUrl: 'http://localhost:54321/current.jpg',
  reportedUsername: 'oldname',
  reportedAvatarUrl: 'http://localhost:54321/reported.jpg',
  reports: [{ reason: 'offensive', note: null, createdAt: '2026-11-06T10:00:00Z' }],
};

test('reportsQueue_profileEntry_showsCurrentAndReportedAndRealName', async () => {
  serve([profileItem]);
  renderApp('/admin/reports');
  const article = (await screen.findByText('@newname')).closest('article')!;
  expect(within(article).getByText('Profile')).toBeInTheDocument();
  expect(within(article).getByText('@oldname')).toBeInTheDocument();
  expect(within(article).getByText(/Pat Real/)).toBeInTheDocument();
  const srcs = Array.from(article.querySelectorAll('img')).map((i) => i.getAttribute('src'));
  expect(srcs).toEqual(['http://localhost:54321/current.jpg', 'http://localhost:54321/reported.jpg']);
  expect(within(article).getByRole('link', { name: 'Open' })).toHaveAttribute('href', '/users/u-5');
  expect(within(article).getByRole('button', { name: 'Remove photo' })).toBeInTheDocument();
  expect(within(article).getByRole('button', { name: 'Reset username' })).toBeInTheDocument();
  expect(within(article).getByRole('button', { name: 'Dismiss' })).toBeInTheDocument();
  expectNoEmoji();
});

test('reportsQueue_profile_reportedPhotoFailingToLoadSaysReplaced', async () => {
  serve([profileItem]);
  renderApp('/admin/reports');
  const article = (await screen.findByText('@newname')).closest('article')!;
  const reported = article.querySelectorAll('img')[1];
  reported.dispatchEvent(new Event('error'));
  expect(await within(article).findByText('Photo already replaced.')).toBeInTheDocument();
});

test('reportsQueue_profile_noPhotoReportedOrCurrent', async () => {
  serve([{ ...profileItem, avatarUrl: null, reportedAvatarUrl: null }]);
  renderApp('/admin/reports');
  const article = (await screen.findByText('@newname')).closest('article')!;
  expect(within(article).getByText('No photo')).toBeInTheDocument();
  expect(article.querySelectorAll('img')).toHaveLength(0);
  expect(within(article).queryByRole('button', { name: 'Remove photo' })).not.toBeInTheDocument();
});

test.each([
  ['Remove photo', 'remove-photo', 'Remove photo'],
  ['Reset username', 'reset-username', 'Reset username'],
])('reportsQueue_profile_%s_asksForReason', async (label, path, confirm) => {
  serve([profileItem]);
  let body: unknown;
  server.use(
    http.post(`${BASE}/api/admin/users/u-5/${path}`, async ({ request }) => {
      body = await request.json();
      return new HttpResponse(null, { status: 204 });
    }),
  );
  renderApp('/admin/reports');
  await userEvent.click(await screen.findByRole('button', { name: label }));
  const dialog = await screen.findByRole('dialog');
  // A profile has a person, not an author; both actions email them (ProfileActionedEvent).
  expect(within(dialog).getByText('The person will get an email with your reason.')).toBeInTheDocument();
  expect(within(dialog).queryByText('The author will get an email with your reason.')).not.toBeInTheDocument();
  await userEvent.type(within(dialog).getByLabelText('Reason'), 'Inappropriate');
  serve([]);
  await userEvent.click(within(dialog).getByRole('button', { name: confirm }));
  await waitFor(() => expect(body).toEqual({ reason: 'Inappropriate' }));
  expect(await screen.findByText('No open reports.')).toBeInTheDocument();
});

test('reportsQueue_profile_photoChangedKeepsTheItemAndRefetches', async () => {
  let lists = 0;
  serve([profileItem]);
  server.use(
    http.get(`${BASE}/api/admin/reports`, () => {
      lists++;
      return HttpResponse.json(pageOf([profileItem]));
    }),
    http.post(`${BASE}/api/admin/users/u-5/remove-photo`, () =>
      HttpResponse.json(
        { status: 409, code: 'photo_changed', detail: 'The photo has changed since this report.' },
        { status: 409 },
      ),
    ),
  );
  renderApp('/admin/reports');
  await userEvent.click(await screen.findByRole('button', { name: 'Remove photo' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.type(within(dialog).getByLabelText('Reason'), 'Bad');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Remove photo' }));
  expect(await screen.findByText('The photo has changed since this report.')).toBeInTheDocument();
  await waitFor(() => expect(lists).toBe(2));
  expect(screen.getByText('@newname')).toBeInTheDocument();
});

test('reportsQueue_profile_404SaysAlreadyHandled', async () => {
  let lists = 0;
  serve([profileItem]);
  server.use(
    http.get(`${BASE}/api/admin/reports`, () => {
      lists++;
      return HttpResponse.json(pageOf(lists === 1 ? [profileItem] : []));
    }),
    http.post(`${BASE}/api/admin/users/u-5/reset-username`, () =>
      HttpResponse.json({ status: 404, detail: 'none' }, { status: 404 }),
    ),
  );
  renderApp('/admin/reports');
  await userEvent.click(await screen.findByRole('button', { name: 'Reset username' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.type(within(dialog).getByLabelText('Reason'), 'Bad');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Reset username' }));
  expect(await screen.findByText('This was already handled.')).toBeInTheDocument();
  await waitFor(() => expect(screen.queryByText('@newname')).not.toBeInTheDocument());
});

test('reportsQueue_profile_dismissRemovesTheItem', async () => {
  serve([profileItem]);
  let dismissed = false;
  server.use(
    http.post(`${BASE}/api/admin/reports/users/u-5/dismiss`, () => {
      dismissed = true;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  renderApp('/admin/reports');
  await userEvent.click(await screen.findByRole('button', { name: 'Dismiss' }));
  serve([]);
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Dismiss' }));
  await waitFor(() => expect(dismissed).toBe(true));
  expect(await screen.findByText('No open reports.')).toBeInTheDocument();
});
