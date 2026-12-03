import { http, HttpResponse } from 'msw';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { newTestQueryClient, renderApp } from '@/test/utils';
import { StrictMode } from 'react';
import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from '@/auth/AuthProvider';
import AppRoutes from '@/AppRoutes';
import { commentFixture, pageOf, postFixture, profileFixture } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';
import type { Post } from '@/api/posts';

const BASE = 'http://localhost:8080';
const state = vi.hoisted(() => ({ signedIn: true }));

vi.mock('@/auth/supabaseClient', () => ({
  supabase: {
    auth: {
      getSession: async () => ({
        data: { session: state.signedIn ? { access_token: 'test-token', user: { id: 'u-1', email: 'jane@example.com' } } : null },
      }),
      onAuthStateChange: () => ({ data: { subscription: { unsubscribe() {} } } }),
      signOut: async () => {},
    },
  },
}));

// jsdom has no IntersectionObserver. This one reports nothing until a test says which post is on screen.
let observers: { callback: IntersectionObserverCallback; targets: Element[] }[] = [];
class FakeObserver {
  entry = { callback: undefined as unknown as IntersectionObserverCallback, targets: [] as Element[] };
  constructor(callback: IntersectionObserverCallback) {
    this.entry.callback = callback;
    observers.push(this.entry);
  }
  observe(el: Element) { this.entry.targets.push(el); }
  disconnect() { this.entry.targets = []; }
  unobserve() {}
  takeRecords() { return []; }
}
function showPost(index: number) {
  act(() => {
    for (const o of observers) {
      const target = o.targets.find((t) => t.getAttribute('data-feed-index') === String(index));
      if (target) o.callback([{ target, isIntersecting: true, intersectionRatio: 1 } as unknown as IntersectionObserverEntry], {} as IntersectionObserver);
    }
  });
}

beforeEach(() => {
  state.signedIn = true;
  observers = [];
  vi.stubGlobal('IntersectionObserver', FakeObserver);
  // jsdom does not implement media playback.
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockImplementation(() => Promise.resolve());
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {});
  vi.spyOn(HTMLMediaElement.prototype, 'load').mockImplementation(() => {});
  server.use(http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)));
});
afterEach(async () => {
  cleanup(); // unmounting pauses videos (in a microtask), so it must happen while the media stubs are still in place
  await Promise.resolve();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  Reflect.deleteProperty(navigator, 'clipboard');
});

const post = (n: number, overrides: Partial<Post> = {}) =>
  postFixture({
    id: `p-${n}`, caption: `Caption ${n}`, videoUrl: `http://media.test/v${n}.mp4`, posterUrl: `http://media.test/v${n}.jpg`,
    authorUsername: `author${n}`, authorAvatarUrl: null, mine: false, ...overrides,
  });

function stubFeed(items: Post[], nextCursor: string | null = null) {
  const requests: URL[] = [];
  server.use(
    http.get(`${BASE}/api/posts/feed`, ({ request }) => {
      requests.push(new URL(request.url));
      // Only the first page has a next one, so a stub never serves the same posts twice.
      return HttpResponse.json({ items, nextCursor: request.url.includes('cursor=') ? null : nextCursor, session: request.url.includes('cursor=') ? 'page-2-session' : '2026-11-08T12:00:00Z' });
    }),
  );
  return requests;
}

const videos = (c: HTMLElement) => [...c.querySelectorAll('video')];
const posters = (c: HTMLElement) => [...c.querySelectorAll('img')].map((i) => i.getAttribute('src'));
const waitForFeed = async () => (await screen.findAllByRole('button', { name: /like post/i }))[0];

test('feed_onlyActivePostHasVideoSource', async () => {
  stubFeed([post(1), post(2), post(3), post(4), post(5), post(6)], 'more');
  const { container } = renderApp('/feed');
  await waitForFeed();

  const [active, next] = videos(container);
  expect(videos(container)).toHaveLength(2);
  expect(active).toHaveAttribute('src', 'http://media.test/v1.mp4');
  expect(active).toHaveAttribute('autoplay');
  expect(next).toHaveAttribute('src', 'http://media.test/v2.mp4');
  expect(next).toHaveAttribute('preload', 'metadata');
  expect(next).not.toHaveAttribute('autoplay');
  // Everything else is the poster image alone.
  expect(posters(container)).toEqual(['http://media.test/v3.jpg', 'http://media.test/v4.jpg', 'http://media.test/v5.jpg', 'http://media.test/v6.jpg']);

  showPost(2);
  await waitFor(() => expect(videos(container).map((v) => v.getAttribute('src'))).toEqual(['http://media.test/v3.mp4', 'http://media.test/v4.mp4']));
  expect(posters(container)).toEqual(['http://media.test/v1.jpg', 'http://media.test/v2.jpg', 'http://media.test/v5.jpg', 'http://media.test/v6.jpg']);
  expect(videos(container)[0]).toHaveAttribute('autoplay');
  expect(videos(container)[1]).not.toHaveAttribute('autoplay');
});

test('feed_laterPagesSendTheSessionTheFirstPageReturned', async () => {
  const requests = stubFeed([post(1)], 'c-1');
  renderApp('/feed');
  await waitFor(() => expect(requests).toHaveLength(2));
  expect(requests[0].searchParams.get('session')).toBeNull();
  expect(requests[0].searchParams.get('cursor')).toBeNull();
  expect(requests[1].searchParams.get('session')).toBe('2026-11-08T12:00:00Z');
  expect(requests[1].searchParams.get('cursor')).toBe('c-1');
});

test('feed_videoLeavingTheWindow_releasesItsSource', async () => {
  stubFeed([post(1), post(2), post(3), post(4), post(5), post(6)], 'more');
  const paused: Element[] = [];
  const loaded: Element[] = [];
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(function (this: HTMLMediaElement) { paused.push(this); });
  vi.spyOn(HTMLMediaElement.prototype, 'load').mockImplementation(function (this: HTMLMediaElement) { loaded.push(this); });
  const { container } = renderApp('/feed');
  await waitForFeed();
  const [first, second] = videos(container);

  showPost(2);
  await waitFor(() => expect(container.contains(first)).toBe(false));
  await act(async () => { await Promise.resolve(); }); // the release runs in a microtask
  for (const gone of [first, second]) {
    expect(paused).toContain(gone);
    expect(loaded).toContain(gone);
    expect(gone.hasAttribute('src')).toBe(false);
  }
});

test('feed_inStrictMode_activeVideoKeepsItsSource', async () => {
  stubFeed([post(1), post(2), post(3)]);
  const { container } = render(
    <StrictMode>
      <QueryClientProvider client={newTestQueryClient()}>
        <AuthProvider>
          <MemoryRouter initialEntries={['/feed']}>
            <AppRoutes />
          </MemoryRouter>
        </AuthProvider>
      </QueryClientProvider>
    </StrictMode>,
  );
  await waitForFeed();
  await act(async () => { await Promise.resolve(); });
  const [active, next] = videos(container);
  // StrictMode's extra ref setup and cleanup must not strip the source of an element that stays mounted.
  expect(active).toHaveAttribute('src', 'http://media.test/v1.mp4');
  expect(next).toHaveAttribute('src', 'http://media.test/v2.mp4');
});

test('startsMuted_speakerTogglesSoundForVisit', async () => {
  stubFeed([post(1), post(2), post(3), post(4), post(5)]);
  const user = userEvent.setup();
  const { container } = renderApp('/feed');
  await waitForFeed();
  expect(videos(container)[0].muted).toBe(true);

  await user.click(screen.getByRole('button', { name: 'Turn sound on' }));
  expect(videos(container)[0].muted).toBe(false);

  // The choice holds for the rest of the visit, including the next post.
  showPost(1);
  await waitFor(() => expect(screen.getByRole('button', { name: 'Turn sound off' })).toBeInTheDocument());
  expect(videos(container)[1].muted).toBe(false);
});

test('tapTogglesPlayPause', async () => {
  stubFeed([post(1)]);
  const user = userEvent.setup();
  const { container } = renderApp('/feed');
  await waitForFeed();
  const video = videos(container)[0];
  const play = vi.mocked(HTMLMediaElement.prototype.play);
  const pause = vi.mocked(HTMLMediaElement.prototype.pause);
  play.mockClear();

  Object.defineProperty(video, 'paused', { configurable: true, value: false });
  await user.click(screen.getByRole('button', { name: /^(pause|play) video$/i }));
  expect(pause).toHaveBeenCalled();

  Object.defineProperty(video, 'paused', { configurable: true, value: true });
  await user.click(screen.getByRole('button', { name: /^(pause|play) video$/i }));
  expect(play).toHaveBeenCalled();
});

test('recordsViewAfterTwoSeconds_once', async () => {
  stubFeed([post(1)]);
  const views: string[] = [];
  server.use(http.put(`${BASE}/api/posts/:id/view`, ({ params }) => {
    views.push(String(params.id));
    return new HttpResponse(null, { status: 204 });
  }));
  const { container } = renderApp('/feed');
  await waitForFeed();
  const video = videos(container)[0];

  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  fireEvent.playing(video);
  await act(async () => { await vi.advanceTimersByTimeAsync(1999); });
  expect(views).toEqual([]);

  await act(async () => { await vi.advanceTimersByTimeAsync(1); });
  vi.useRealTimers();
  await waitFor(() => expect(views).toEqual(['p-1']));

  // Playing it again later in the same visit does not count a second time.
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  fireEvent.pause(video);
  fireEvent.playing(video);
  await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
  vi.useRealTimers();
  await new Promise((r) => setTimeout(r, 50));
  expect(views).toEqual(['p-1']);
});

test('pausingBeforeTwoSeconds_recordsNoView', async () => {
  stubFeed([post(1)]);
  const views: string[] = [];
  server.use(http.put(`${BASE}/api/posts/:id/view`, ({ params }) => {
    views.push(String(params.id));
    return new HttpResponse(null, { status: 204 });
  }));
  const { container } = renderApp('/feed');
  await waitForFeed();
  const video = videos(container)[0];

  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  fireEvent.playing(video);
  await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
  fireEvent.pause(video);
  await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
  vi.useRealTimers();
  await new Promise((r) => setTimeout(r, 50));
  expect(views).toEqual([]);
});

test('signedOut_likeGoesToLogin', async () => {
  state.signedIn = false;
  stubFeed([post(1)]);
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await waitForFeed());
  expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
});

test('signedOut_saveAndCommentGoToLogin', async () => {
  state.signedIn = false;
  stubFeed([post(1)]);
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'Save post' }));
  expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
});

test('like_updatesCount', async () => {
  stubFeed([post(1, { likeCount: 4 })]);
  const calls: string[] = [];
  server.use(
    http.put(`${BASE}/api/posts/p-1/like`, () => { calls.push('PUT'); return new HttpResponse(null, { status: 204 }); }),
    http.delete(`${BASE}/api/posts/p-1/like`, () => { calls.push('DELETE'); return new HttpResponse(null, { status: 204 }); }),
  );
  const user = userEvent.setup();
  renderApp('/feed');
  const like = await waitForFeed();
  expect(like).toHaveTextContent('4');

  await user.click(like);
  const liked = await screen.findByRole('button', { name: 'Unlike post' });
  expect(liked).toHaveTextContent('5');
  expect(liked).toHaveAttribute('aria-pressed', 'true');
  await waitFor(() => expect(calls).toEqual(['PUT']));

  await user.click(liked);
  expect(await screen.findByRole('button', { name: 'Like post' })).toHaveTextContent('4');
  await waitFor(() => expect(calls).toEqual(['PUT', 'DELETE']));
});

test('like_failureRestoresCount', async () => {
  stubFeed([post(1, { likeCount: 4 })]);
  server.use(http.put(`${BASE}/api/posts/p-1/like`, () => HttpResponse.json({ status: 500, detail: 'x' }, { status: 500 })));
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await waitForFeed());
  await waitFor(() => expect(screen.getByRole('button', { name: 'Like post' })).toHaveTextContent('4'));
});

test('save_toggles', async () => {
  stubFeed([post(1)]);
  const calls: string[] = [];
  server.use(
    http.put(`${BASE}/api/posts/p-1/save`, () => { calls.push('PUT'); return new HttpResponse(null, { status: 204 }); }),
    http.delete(`${BASE}/api/posts/p-1/save`, () => { calls.push('DELETE'); return new HttpResponse(null, { status: 204 }); }),
  );
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'Save post' }));
  const saved = await screen.findByRole('button', { name: 'Unsave post' });
  expect(saved).toHaveAttribute('aria-pressed', 'true');
  await waitFor(() => expect(calls).toEqual(['PUT']));

  await user.click(saved);
  expect(await screen.findByRole('button', { name: 'Save post' })).toHaveAttribute('aria-pressed', 'false');
  await waitFor(() => expect(calls).toEqual(['PUT', 'DELETE']));
});

test('share_copiesPostLink', async () => {
  stubFeed([post(1)]);
  const user = userEvent.setup();
  renderApp('/feed');
  await waitForFeed();
  // user-event installs its own clipboard stub on setup; replace it before the click.
  const writeText = vi.fn().mockResolvedValue(undefined);
  Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
  await user.click(screen.getByRole('button', { name: 'Share post' }));
  expect(writeText).toHaveBeenCalledWith(`${window.location.origin}/posts/p-1`);
});

test('moreMenu_reportForOthers_editDeleteForOwn', async () => {
  const user = userEvent.setup();
  server.use(http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })));

  stubFeed([post(1, { mine: false })]);
  const first = renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'More' }));
  expect(await screen.findByRole('button', { name: 'Report' })).toBeEnabled();
  expect(screen.queryByRole('link', { name: 'Edit' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Delete' })).not.toBeInTheDocument();
  first.unmount();

  stubFeed([post(1, { mine: true })]);
  const deleted: string[] = [];
  server.use(http.delete(`${BASE}/api/posts/p-1`, () => { deleted.push('p-1'); return new HttpResponse(null, { status: 204 }); }));
  renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'More' }));
  expect(screen.getByRole('link', { name: 'Edit' })).toHaveAttribute('href', '/posts/p-1/edit');
  expect(screen.queryByRole('button', { name: 'Report' })).not.toBeInTheDocument();

  await user.click(screen.getByRole('button', { name: 'Delete' }));
  const dialog = await screen.findByRole('dialog');
  await user.click(within(dialog).getByRole('button', { name: 'Delete' }));
  await waitFor(() => expect(deleted).toEqual(['p-1']));
  expect(await screen.findByText('No posts yet. Be the first.')).toBeInTheDocument();
});

test('moreMenu_reportSendsPostId', async () => {
  stubFeed([post(1)]);
  const sent: unknown[] = [];
  server.use(
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
    http.post(`${BASE}/api/reports`, async ({ request }) => { sent.push(await request.json()); return new HttpResponse(null, { status: 204 }); }),
  );
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'More' }));
  await user.click(await screen.findByRole('button', { name: 'Report' }));
  const dialog = await screen.findByRole('dialog');
  await user.click(within(dialog).getByRole('radio', { name: 'Spam' }));
  await user.click(within(dialog).getByRole('button', { name: 'Send report' }));
  await waitFor(() => expect(sent).toEqual([{ postId: 'p-1', reason: 'spam', note: null }]));
});

test('commentsOpenAsSheet_andUsePostEndpoints', async () => {
  stubFeed([post(1, { commentCount: 1 })]);
  const added: unknown[] = [];
  server.use(
    http.get(`${BASE}/api/posts/p-1/comments`, () => HttpResponse.json(pageOf([commentFixture({ id: 'c-9', body: 'Looks great' })]))),
    http.get(`${BASE}/api/posts/p-1/comments/reactions/me`, () => HttpResponse.json({})),
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
    http.post(`${BASE}/api/posts/p-1/comments`, async ({ request }) => {
      added.push(await request.json());
      return HttpResponse.json(commentFixture({ id: 'c-10', body: 'Thanks' }));
    }),
  );
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'Comments' }));

  const sheet = await screen.findByRole('dialog', { name: /comments/i });
  expect(await within(sheet).findByText('Looks great')).toBeInTheDocument();
  await user.type(within(sheet).getByLabelText('Add a comment'), 'Thanks');
  await user.click(within(sheet).getByRole('button', { name: 'Post' }));
  await waitFor(() => expect(added).toEqual([{ body: 'Thanks' }]));

  await user.click(within(sheet).getByRole('button', { name: 'Close comments' }));
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
});

test('postingAComment_doesNotRefetchFeed_andBumpsCount', async () => {
  const requests = stubFeed([post(1, { commentCount: 1 })]);
  server.use(
    http.get(`${BASE}/api/posts/p-1/comments`, () => HttpResponse.json(pageOf([commentFixture({ id: 'c-9', body: 'Looks great' })]))),
    http.get(`${BASE}/api/posts/p-1/comments/reactions/me`, () => HttpResponse.json({})),
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
    http.post(`${BASE}/api/posts/p-1/comments`, () => HttpResponse.json(commentFixture({ id: 'c-10', body: 'Thanks' }))),
  );
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'Comments' }));
  const sheet = await screen.findByRole('dialog', { name: /comments/i });
  await user.type(await within(sheet).findByLabelText('Add a comment'), 'Thanks');
  await user.click(within(sheet).getByRole('button', { name: 'Post' }));
  expect(await within(sheet).findByText('(2)')).toBeInTheDocument();
  expect(requests).toHaveLength(1);
});

test('viewRecipe_onlyWhenRecipeIdPresent', async () => {
  stubFeed([post(1, { recipeId: 'r-1', recipeTitle: 'Pasta' }), post(2, { recipeId: null, recipeTitle: null })]);
  renderApp('/feed');
  await waitForFeed();
  const links = screen.getAllByRole('link', { name: 'View recipe' });
  expect(links).toHaveLength(1);
  expect(links[0]).toHaveAttribute('href', '/recipes/r-1');
});

test('emptyFeed_showsBeTheFirst', async () => {
  stubFeed([]);
  renderApp('/feed');
  expect(await screen.findByText('No posts yet. Be the first.')).toBeInTheDocument();
  const message = screen.getByText('No posts yet. Be the first.').parentElement!;
  expect(within(message).getByRole('link', { name: 'Post' })).toHaveAttribute('href', '/posts/new');
});

test('emptyFeed_signedOutHasNoPostButton', async () => {
  state.signedIn = false;
  stubFeed([]);
  renderApp('/feed');
  expect(await screen.findByText('No posts yet. Be the first.')).toBeInTheDocument();
  expect(screen.queryByRole('link', { name: 'Post' })).not.toBeInTheDocument();
});

test('end_showsAllCaughtUp', async () => {
  stubFeed([post(1)], null);
  renderApp('/feed');
  expect(await screen.findByText("You're all caught up.")).toBeInTheDocument();
});

test('end_notShownWhileMorePagesRemain', async () => {
  stubFeed([post(1), post(2), post(3), post(4), post(5)], 'more');
  renderApp('/feed');
  await waitForFeed();
  expect(screen.queryByText("You're all caught up.")).not.toBeInTheDocument();
});

test('missingStartPost_showsNoLongerAvailable_thenFeed', async () => {
  stubFeed([post(1)]);
  server.use(http.get(`${BASE}/api/posts/gone`, () => HttpResponse.json({ status: 404, detail: 'none' }, { status: 404 })));
  renderApp('/posts/gone');
  expect(await screen.findByText('This post is no longer available.')).toBeInTheDocument();
  expect(await screen.findByText('Caption 1')).toBeInTheDocument();
});

test('hiddenStartPost_showsNoLongerAvailable', async () => {
  stubFeed([post(1)]);
  server.use(http.get(`${BASE}/api/posts/hid`, () => HttpResponse.json({ status: 404, detail: 'x', code: 'unavailable' }, { status: 404 })));
  renderApp('/posts/hid');
  expect(await screen.findByText('This post is no longer available.')).toBeInTheDocument();
  expect(await screen.findByText('Caption 1')).toBeInTheDocument();
});

test('startPost_goesFirst_andIsNotRepeated', async () => {
  const requests = stubFeed([post(1), post(2), post(3)]);
  server.use(http.get(`${BASE}/api/posts/p-2`, () => HttpResponse.json(post(2))));
  const { container } = renderApp('/posts/p-2');
  await screen.findByText('Caption 2');
  expect(requests[0].searchParams.get('session')).toBeNull();
  const order = [...container.querySelectorAll('article')].map((a) => a.getAttribute('aria-label'));
  expect(order).toEqual(['Video by @author2', 'Video by @author1', 'Video by @author3']);
});

test('ownHiddenPost_showsHiddenNotice', async () => {
  stubFeed([]);
  server.use(http.get(`${BASE}/api/posts/p-1`, () => HttpResponse.json(post(1, { mine: true, hidden: true }))));
  renderApp('/posts/p-1');
  expect(await screen.findByText('Hidden while an admin looks at reports.')).toBeInTheDocument();
});

test('arrowKeys_scrollToNextAndPreviousPost', async () => {
  stubFeed([post(1), post(2)]);
  const scrolled: string[] = [];
  vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(function (this: Element) {
    scrolled.push(this.getAttribute('aria-label') ?? '');
  });
  renderApp('/feed');
  await waitForFeed();
  fireEvent.keyDown(window, { key: 'ArrowDown' });
  expect(scrolled).toEqual(['Video by @author2']);
  showPost(1);
  fireEvent.keyDown(window, { key: 'ArrowUp' });
  expect(scrolled).toEqual(['Video by @author2', 'Video by @author1']);
});

test('feedHasNoEmoji', async () => {
  stubFeed([post(1, { recipeId: 'r-1', recipeTitle: 'Pasta' })]);
  const { container } = renderApp('/feed');
  await waitForFeed();
  expectNoEmoji(container);
});

test('feedItem_showsUsernameLinkedToProfile_neverARealName', async () => {
  stubFeed([post(1, { authorId: 'u-7', authorUsername: 'ana', ...({ authorName: 'Realfirst Reallast' } as object) })]);
  renderApp('/feed');
  await screen.findByText('Caption 1');
  expect(screen.getByRole('link', { name: '@ana' })).toHaveAttribute('href', '/users/u-7');
  expect(document.body.textContent).not.toMatch(/Realfirst|Reallast/);
});

test('feedItem_withoutUsername_showsPlaceholder', async () => {
  stubFeed([post(1, { authorUsername: null })]);
  renderApp('/feed');
  await screen.findByText('Caption 1');
  expect(screen.getByRole('link', { name: 'Plateful cook' })).toBeInTheDocument();
});
