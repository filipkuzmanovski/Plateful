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

test('commentLink_opensTheStartPostsCommentsAndFindsTheCommentOnALaterPage', async () => {
  stubFeed([post(1, { commentCount: 2 }), post(2)]);
  vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(() => {});
  server.use(
    http.get(`${BASE}/api/posts/p-1`, () => HttpResponse.json(post(1, { commentCount: 2 }))),
    http.get(`${BASE}/api/posts/p-1/comments`, ({ request }) => {
      const n = Number(new URL(request.url).searchParams.get('page') ?? 0);
      const content = n === 0 ? [commentFixture({ id: 'c-1', body: 'First page' })] : [commentFixture({ id: 'c-9', body: 'Reported one' })];
      return HttpResponse.json(pageOf(content, { number: n, totalPages: 2 }));
    }),
    http.get(`${BASE}/api/posts/p-1/comments/reactions/me`, () => HttpResponse.json({})),
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
  );
  const { container } = renderApp('/posts/p-1?comment=c-9');
  const sheet = await screen.findByRole('dialog', { name: /comments/i });
  const item = (await within(sheet).findByText('Reported one')).closest('li')!;
  await waitFor(() => expect(item).toHaveAttribute('data-highlighted', 'true'));
  // The post is still first in the feed.
  const order = [...container.querySelectorAll('article')].map((a) => a.getAttribute('aria-label'));
  expect(order[0]).toBe('Video by @author1');
});

test('startPost_withoutACommentParam_keepsTheCommentsClosed', async () => {
  stubFeed([post(1), post(2)]);
  server.use(http.get(`${BASE}/api/posts/p-1`, () => HttpResponse.json(post(1))));
  renderApp('/posts/p-1');
  await screen.findByText('Caption 1');
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
});

test('commentAuthor_opensTheirProfile_fromTheFeedSheet', async () => {
  stubFeed([post(1, { commentCount: 1 })]);
  server.use(
    http.get(`${BASE}/api/posts/p-1/comments`, () =>
      HttpResponse.json(pageOf([commentFixture({ id: 'c-9', body: 'Looks great', user: { id: 'u-2', username: 'bob_smith', avatarUrl: null } })])),
    ),
    http.get(`${BASE}/api/posts/p-1/comments/reactions/me`, () => HttpResponse.json({})),
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
    http.get(`${BASE}/api/users/u-2`, () => HttpResponse.json({ id: 'u-2', username: 'bob_smith', avatarUrl: null })),
    http.get(`${BASE}/api/users/u-2/recipes`, () => HttpResponse.json(pageOf([]))),
  );
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'Comments' }));
  const sheet = await screen.findByRole('dialog', { name: /comments/i });
  const link = await within(sheet).findByRole('link', { name: '@bob_smith' });
  expect(link).toHaveAttribute('href', '/users/u-2');
  await user.click(link);
  expect(await screen.findByRole('heading', { name: '@bob_smith' })).toBeInTheDocument();
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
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

// --- A failed page keeps what is loaded and offers Retry ---

test('nextPageFails_keepsLoadedPosts_andRetryLoadsMore', async () => {
  let failNext = true;
  server.use(
    http.get(`${BASE}/api/posts/feed`, ({ request }) => {
      if (!new URL(request.url).searchParams.has('cursor')) {
        return HttpResponse.json({ items: [post(1)], nextCursor: 'c-1', session: '2026-11-08T12:00:00Z' });
      }
      if (failNext) {
        failNext = false;
        return new HttpResponse(null, { status: 500 });
      }
      return HttpResponse.json({ items: [post(2)], nextCursor: null, session: 'page-2-session' });
    }),
  );
  renderApp('/feed');

  await screen.findByText("Couldn't load more.");
  expect(screen.getByText('Caption 1')).toBeInTheDocument();
  expect(screen.queryByText("Couldn't load the feed.")).not.toBeInTheDocument();

  await userEvent.click(screen.getByRole('button', { name: 'Retry' }));

  await screen.findByText('Caption 2');
  expect(screen.getByText('Caption 1')).toBeInTheDocument();
  expect(screen.queryByText("Couldn't load more.")).not.toBeInTheDocument();
  expect(screen.getByText("You're all caught up.")).toBeInTheDocument();
});

test('emptyLoadedList_nextPageFails_showsErrorWithRetry_andLoadingWhileItRuns', async () => {
  let calls = 0;
  let release!: () => void;
  const gate = new Promise<void>((r) => { release = r; });
  server.use(
    http.get(`${BASE}/api/posts/feed`, async ({ request }) => {
      if (!new URL(request.url).searchParams.has('cursor')) {
        return HttpResponse.json({ items: [], nextCursor: 'c-1', session: '2026-11-08T12:00:00Z' });
      }
      calls += 1;
      if (calls === 1) return new HttpResponse(null, { status: 500 });
      await gate;
      return HttpResponse.json({ items: [post(9)], nextCursor: null, session: 'page-2-session' });
    }),
  );
  renderApp('/feed');

  await screen.findByText("Couldn't load the feed.");
  await userEvent.click(screen.getByRole('button', { name: 'Retry' }));

  expect(await screen.findByRole('status')).toHaveTextContent('Loading…');
  expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument();
  release();
  await screen.findByText('Caption 9');
  expect(screen.queryByText("Couldn't load the feed.")).not.toBeInTheDocument();
});

test('firstPageFails_showsErrorWithRetry_thatLoadsTheFeed', async () => {
  let fail = true;
  server.use(
    http.get(`${BASE}/api/posts/feed`, () => {
      if (fail) {
        fail = false;
        return new HttpResponse(null, { status: 500 });
      }
      return HttpResponse.json({ items: [post(1)], nextCursor: null, session: '2026-11-08T12:00:00Z' });
    }),
  );
  renderApp('/feed');

  await screen.findByText("Couldn't load the feed.");
  await userEvent.click(screen.getByRole('button', { name: 'Retry' }));

  await screen.findByText('Caption 1');
  expect(screen.queryByText("Couldn't load the feed.")).not.toBeInTheDocument();
});

// --- Tabs, follow and block in the feed (spec 6.1) ---

/** Answers the feed per tab: `following=true` gets `following`, anything else gets `forYou`. */
function stubTabs(forYou: Post[], following: Post[], followingNext: string | null = null) {
  const requests: URL[] = [];
  server.use(
    http.get(`${BASE}/api/posts/feed`, ({ request }) => {
      const url = new URL(request.url);
      requests.push(url);
      const items = url.searchParams.get('following') === 'true' ? following : forYou;
      const later = url.searchParams.has('cursor');
      return HttpResponse.json({ items: later ? [] : items, nextCursor: later ? null : followingNext, session: '2026-11-08T12:00:00Z' });
    }),
  );
  return requests;
}

const myCounts = (followingCount: number) =>
  server.use(http.get(`${BASE}/api/users/u-1`, () => HttpResponse.json({
    id: 'u-1', username: 'jane_doe', avatarUrl: null, followerCount: 0, followingCount, followedByMe: false, blockedByMe: false,
  })));

test('tabs_signedIn_showForYouAndFollowing', async () => {
  stubFeed([post(1)]);
  renderApp('/feed');
  await waitForFeed();
  const tabs = screen.getByRole('navigation', { name: 'Feed' });
  expect(within(tabs).getByRole('link', { name: 'For you' })).toHaveAttribute('aria-current', 'page');
  expect(within(tabs).getByRole('link', { name: 'Following' })).toHaveAttribute('href', '/feed?tab=following');
  expect(within(tabs).getByRole('link', { name: 'Following' })).not.toHaveAttribute('aria-current');
});

test('tabs_signedOut_onlyTheFeed_andTabFollowingFallsBackToForYou', async () => {
  state.signedIn = false;
  const requests = stubFeed([post(1)]);
  renderApp('/feed?tab=following');
  await waitForFeed();
  expect(screen.queryByRole('navigation', { name: 'Feed' })).not.toBeInTheDocument();
  expect(screen.queryByRole('link', { name: 'Following' })).not.toBeInTheDocument();
  expect(requests.length).toBeGreaterThan(0);
  for (const r of requests) expect(r.searchParams.get('following')).toBeNull();
  expect(screen.queryByText("Couldn't load the feed.")).not.toBeInTheDocument();
});

test('tabFollowing_requestsFollowingTrue_onEveryPage', async () => {
  const requests = stubTabs([], [post(1)], 'c-1');
  renderApp('/feed?tab=following');
  await waitFor(() => expect(requests).toHaveLength(2));
  expect(requests[0].searchParams.get('following')).toBe('true');
  expect(requests[1].searchParams.get('following')).toBe('true');
  expect(requests[1].searchParams.get('cursor')).toBe('c-1');
  expect(screen.getByRole('link', { name: 'Following' })).toHaveAttribute('aria-current', 'page');
});

test('switchingTabs_showsEachTabsOwnList', async () => {
  const requests = stubTabs([post(1)], [post(2)]);
  const user = userEvent.setup();
  renderApp('/feed');
  expect(await screen.findByText('Caption 1')).toBeInTheDocument();

  await user.click(screen.getByRole('link', { name: 'Following' }));
  expect(await screen.findByText('Caption 2')).toBeInTheDocument();
  expect(screen.queryByText('Caption 1')).not.toBeInTheDocument();
  expect(requests.at(-1)!.searchParams.get('following')).toBe('true');

  // Back on For you, the cached list comes back without mixing in the other tab's posts.
  await user.click(screen.getByRole('link', { name: 'For you' }));
  expect(await screen.findByText('Caption 1')).toBeInTheDocument();
  expect(screen.queryByText('Caption 2')).not.toBeInTheDocument();
});

test('emptyFollowing_followingNobody_showsFollowCooksAndGoToForYou', async () => {
  const requests = stubTabs([post(1)], []);
  myCounts(0);
  const user = userEvent.setup();
  const { container } = renderApp('/feed?tab=following');
  expect(await screen.findByText('Follow cooks to see their posts here.')).toBeInTheDocument();
  const go = screen.getByRole('link', { name: 'Go to For you' });
  expect(go).toHaveAttribute('href', '/feed');
  expect(screen.queryByText("You're all caught up.")).not.toBeInTheDocument();
  expectNoEmoji(container);

  await user.click(go);
  expect(await screen.findByText('Caption 1')).toBeInTheDocument();
  expect(requests.at(-1)!.searchParams.get('following')).toBeNull();
});

test('emptyFollowing_followingSomeone_isAllCaughtUp', async () => {
  stubTabs([], []);
  myCounts(3);
  renderApp('/feed?tab=following');
  expect(await screen.findByText("You're all caught up.")).toBeInTheDocument();
  expect(screen.queryByText('Follow cooks to see their posts here.')).not.toBeInTheDocument();
});

test('followingList_endsWithAllCaughtUp', async () => {
  stubTabs([], [post(1, { authorFollowedByMe: true })]);
  renderApp('/feed?tab=following');
  await screen.findByText('Caption 1');
  expect(await screen.findByText("You're all caught up.")).toBeInTheDocument();
});

test('followButton_followsAndBecomesFollowing_forEveryPostByThatAuthor', async () => {
  stubFeed([post(1, { authorId: 'u-7', authorUsername: 'ana' }), post(2, { authorId: 'u-7', authorUsername: 'ana' })]);
  const calls: string[] = [];
  server.use(http.put(`${BASE}/api/users/u-7/follow`, () => { calls.push('PUT'); return new HttpResponse(null, { status: 204 }); }));
  const user = userEvent.setup();
  renderApp('/feed');
  await waitForFeed();
  const follows = screen.getAllByRole('button', { name: 'Follow' });
  expect(follows).toHaveLength(2);

  await user.click(follows[0]);
  await waitFor(() => expect(calls).toEqual(['PUT']));
  expect(screen.getAllByRole('button', { name: 'Following' })).toHaveLength(2);
  expect(screen.queryByRole('button', { name: 'Follow' })).not.toBeInTheDocument();
});

test('followButton_isGoneOnTheNextLoad', async () => {
  stubFeed([post(1, { authorId: 'u-7', authorUsername: 'ana' })]);
  server.use(http.put(`${BASE}/api/users/u-7/follow`, () => new HttpResponse(null, { status: 204 })));
  const qc = newTestQueryClient();
  const user = userEvent.setup();
  const first = renderApp('/feed', qc);
  await waitForFeed();
  await user.click(screen.getByRole('button', { name: 'Follow' }));
  await screen.findByRole('button', { name: 'Following' });
  await waitFor(() => expect(qc.isMutating()).toBe(0));
  first.unmount();

  renderApp('/feed', qc);
  await waitForFeed();
  expect(screen.queryByRole('button', { name: 'Follow' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Following' })).not.toBeInTheDocument();
});

test('followButton_absentOnOwnPostsAndFollowedAuthors', async () => {
  stubFeed([post(1, { mine: true }), post(2, { authorId: 'u-8', authorFollowedByMe: true })]);
  renderApp('/feed');
  await waitForFeed();
  expect(screen.queryByRole('button', { name: 'Follow' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Following' })).not.toBeInTheDocument();
});

test('followButton_failure_goesBackToFollow', async () => {
  stubFeed([post(1, { authorId: 'u-7' })]);
  server.use(http.put(`${BASE}/api/users/u-7/follow`, () => HttpResponse.json({ status: 500, detail: 'x' }, { status: 500 })));
  const user = userEvent.setup();
  renderApp('/feed');
  await waitForFeed();
  await user.click(screen.getByRole('button', { name: 'Follow' }));
  expect(await screen.findByText("Couldn't update your follow. Please try again.")).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Follow' })).toBeInTheDocument();
});

test('followButton_signedOut_goesToSignIn', async () => {
  state.signedIn = false;
  stubFeed([post(1, { authorId: 'u-7' })]);
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'Follow' }));
  expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
});

test('block_removesThatAuthorsPostsInPlace_withoutRefetchingTheFeed', async () => {
  const requests = stubFeed([
    post(1, { authorId: 'u-7', authorUsername: 'ana' }),
    post(2, { authorId: 'u-8', authorUsername: 'bo' }),
    post(3, { authorId: 'u-7', authorUsername: 'ana' }),
  ]);
  const blocked: string[] = [];
  server.use(
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
    http.put(`${BASE}/api/users/u-7/block`, () => { blocked.push('u-7'); return new HttpResponse(null, { status: 204 }); }),
  );
  const user = userEvent.setup();
  renderApp('/feed');
  await waitForFeed();
  await user.click(screen.getAllByRole('button', { name: 'More' })[0]);
  await user.click(screen.getByRole('button', { name: 'Block @ana' }));
  const dialog = await screen.findByRole('dialog');
  expect(within(dialog).getByText('Block @ana?')).toBeInTheDocument();
  expect(within(dialog).getByText(
    "They won't be able to see your posts, comments or profile, and you won't see theirs. The exception is old comments on your own posts and recipes, which you can still delete. They won't be told.",
  )).toBeInTheDocument();
  await user.click(within(dialog).getByRole('button', { name: 'Block' }));

  await waitFor(() => expect(blocked).toEqual(['u-7']));
  await waitFor(() => expect(screen.queryByText('Caption 1')).not.toBeInTheDocument());
  expect(screen.queryByText('Caption 3')).not.toBeInTheDocument();
  expect(screen.getByText('Caption 2')).toBeInTheDocument();
  // The list is filtered where it is: no refetch that would start the feed over.
  await new Promise((r) => setTimeout(r, 50));
  expect(requests).toHaveLength(1);
  expect(screen.queryByText('Caption 1')).not.toBeInTheDocument();
});

test('block_keepsTheViewerOnThePostAfterTheBlockedOne', async () => {
  stubFeed([
    post(1, { authorId: 'u-7', authorUsername: 'ana' }),
    post(2, { authorId: 'u-8', authorUsername: 'bo' }),
    post(3, { authorId: 'u-7', authorUsername: 'ana' }),
    post(4, { authorId: 'u-9', authorUsername: 'cy' }),
  ]);
  server.use(
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
    http.put(`${BASE}/api/users/u-7/block`, () => new HttpResponse(null, { status: 204 })),
  );
  const scrolled: string[] = [];
  vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(function (this: Element) {
    scrolled.push(this.getAttribute('aria-label') ?? '');
  });
  const user = userEvent.setup();
  renderApp('/feed');
  await waitForFeed();
  showPost(2);
  await user.click(screen.getAllByRole('button', { name: 'More' })[2]);
  await user.click(screen.getByRole('button', { name: 'Block @ana' }));
  await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Block' }));

  // Post 1 (above) went too, so without help the screen would skip from post 3 past post 4.
  await waitFor(() => expect(scrolled).toEqual(['Video by @cy']));
});

test('block_notOfferedOnOwnPosts', async () => {
  stubFeed([post(1, { mine: true })]);
  const user = userEvent.setup();
  renderApp('/feed');
  await user.click(await screen.findByRole('button', { name: 'More' }));
  expect(screen.queryByRole('button', { name: /^Block/ })).not.toBeInTheDocument();
});

test('tabsAndFollowHaveNoEmoji', async () => {
  stubFeed([post(1, { authorId: 'u-7' })]);
  const { container } = renderApp('/feed');
  await waitForFeed();
  expect(screen.getByRole('button', { name: 'Follow' })).toBeInTheDocument();
  expectNoEmoji(container);
});

test('followThenLike_stillReloadsTheFollowingTab', async () => {
  let following = false;
  const cook = post(5, { authorId: 'u-7', authorUsername: 'ana' });
  server.use(
    http.get(`${BASE}/api/posts/feed`, ({ request }) => {
      const url = new URL(request.url);
      const items = url.searchParams.get('following') === 'true'
        ? (following ? [{ ...cook, authorFollowedByMe: true }] : [])
        : [cook];
      return HttpResponse.json({ items, nextCursor: null, session: '2026-11-08T12:00:00Z' });
    }),
    http.get(`${BASE}/api/users/u-1`, () => HttpResponse.json({
      id: 'u-1', username: 'jane_doe', avatarUrl: null, followerCount: 0, followingCount: following ? 1 : 0,
      followedByMe: false, blockedByMe: false,
    })),
    http.put(`${BASE}/api/users/u-7/follow`, () => { following = true; return new HttpResponse(null, { status: 204 }); }),
    http.put(`${BASE}/api/posts/p-5/like`, () => new HttpResponse(null, { status: 204 })),
  );
  const user = userEvent.setup();
  renderApp('/feed?tab=following');
  await user.click(await screen.findByRole('link', { name: 'Go to For you' }));
  await user.click(await screen.findByRole('button', { name: 'Follow' }));
  await screen.findByRole('button', { name: 'Following' });
  await waitFor(() => expect(following).toBe(true));
  // A like patches every feed query, the hidden Following one too; that must not cancel its reload.
  await user.click(screen.getByRole('button', { name: 'Like post' }));
  await screen.findByRole('button', { name: 'Unlike post' });

  await user.click(screen.getByRole('link', { name: 'Following' }));
  expect(await screen.findByText('Caption 5')).toBeInTheDocument();
  expect(screen.queryByText('Follow cooks to see their posts here.')).not.toBeInTheDocument();
});

// --- Follows made outside the feed (profile, /me/following) reach the cached feed ---

/** Server state for one cook, u-7 (@ana): For you always has their post; Following has it while it is followed. */
function stubCookServer(initiallyFollowed: boolean) {
  const server_ = { followed: initiallyFollowed, calls: [] as string[] };
  const cook = () => post(5, { authorId: 'u-7', authorUsername: 'ana', authorFollowedByMe: server_.followed });
  server.use(
    http.get(`${BASE}/api/posts/feed`, ({ request }) => {
      const following = new URL(request.url).searchParams.get('following') === 'true';
      const items = following ? (server_.followed ? [cook()] : []) : [cook()];
      return HttpResponse.json({ items, nextCursor: null, session: '2026-11-08T12:00:00Z' });
    }),
    http.get(`${BASE}/api/users/u-1`, () => HttpResponse.json({
      id: 'u-1', username: 'jane_doe', avatarUrl: null, followerCount: 0, followingCount: server_.followed ? 1 : 0,
      followedByMe: false, blockedByMe: false,
    })),
    http.get(`${BASE}/api/users/u-7`, () => HttpResponse.json({
      id: 'u-7', username: 'ana', avatarUrl: null, followerCount: server_.followed ? 1 : 0, followingCount: 0,
      followedByMe: server_.followed, blockedByMe: false,
    })),
    http.get(`${BASE}/api/users/u-7/recipes`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/users/u-7/posts`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
    http.get(`${BASE}/api/users/me/following`, () =>
      HttpResponse.json(pageOf(server_.followed ? [{ id: 'u-7', username: 'ana', avatarUrl: null }] : [])),
    ),
    http.put(`${BASE}/api/users/u-7/follow`, () => { server_.followed = true; server_.calls.push('PUT'); return new HttpResponse(null, { status: 204 }); }),
    http.delete(`${BASE}/api/users/u-7/follow`, () => { server_.followed = false; server_.calls.push('DELETE'); return new HttpResponse(null, { status: 204 }); }),
  );
  return server_;
}

test('followFromProfile_thenTheFollowingTabLoadsTheNewCook_andForYouDropsTheFollowButton', async () => {
  const cookServer = stubCookServer(false);
  const qc = newTestQueryClient();
  const user = userEvent.setup();

  // Both tabs are cached: Following empty, For you with @ana's post and its Follow button.
  const feed = renderApp('/feed?tab=following', qc);
  await user.click(await screen.findByRole('link', { name: 'Go to For you' }));
  expect(await screen.findByRole('button', { name: 'Follow' })).toBeInTheDocument();
  feed.unmount();

  const profile = renderApp('/users/u-7', qc);
  await user.click(await screen.findByRole('button', { name: 'Follow' }));
  await screen.findByRole('button', { name: 'Following' });
  await waitFor(() => expect(qc.isMutating()).toBe(0));
  expect(cookServer.calls).toEqual(['PUT']);
  profile.unmount();

  renderApp('/feed', qc);
  await screen.findByText('Caption 5');
  expect(screen.queryByRole('button', { name: 'Follow' })).not.toBeInTheDocument();
  await user.click(screen.getByRole('link', { name: 'Following' }));
  expect(await screen.findByText('Caption 5')).toBeInTheDocument();
  expect(screen.queryByText('Follow cooks to see their posts here.')).not.toBeInTheDocument();
});

test('unfollowFromTheFollowingList_forYouShowsFollowAgain_andTheFollowingTabReloads', async () => {
  const cookServer = stubCookServer(true);
  const qc = newTestQueryClient();
  const user = userEvent.setup();

  // Both tabs are cached with @ana's post, followed, so no Follow button.
  const feed = renderApp('/feed?tab=following', qc);
  await screen.findByText('Caption 5');
  await user.click(screen.getByRole('link', { name: 'For you' }));
  await screen.findByText('Caption 5');
  expect(screen.queryByRole('button', { name: 'Follow' })).not.toBeInTheDocument();
  feed.unmount();

  const list = renderApp('/me/following', qc);
  await user.click(await screen.findByRole('button', { name: 'Unfollow @ana' }));
  await waitFor(() => expect(qc.isMutating()).toBe(0));
  expect(cookServer.calls).toEqual(['DELETE']);
  list.unmount();

  renderApp('/feed', qc);
  await screen.findByText('Caption 5');
  expect(screen.getByRole('button', { name: 'Follow' })).toBeInTheDocument();
  await user.click(screen.getByRole('link', { name: 'Following' }));
  expect(await screen.findByText('Follow cooks to see their posts here.')).toBeInTheDocument();
  expect(screen.queryByText('Caption 5')).not.toBeInTheDocument();
});

// --- A block that empties the loaded list while more pages remain ---

test('block_thatEmptiesTheLoadedList_fetchesTheNextPage_insteadOfTheEmptyState', async () => {
  // Five posts, all @ana's: the viewer is on the first, too far from the end for the prefetch to have asked for page 2.
  const firstPage = [1, 2, 3, 4, 5].map((n) => post(n, { authorId: 'u-7', authorUsername: 'ana' }));
  const requests: URL[] = [];
  server.use(
    http.get(`${BASE}/api/posts/feed`, ({ request }) => {
      const url = new URL(request.url);
      requests.push(url);
      return url.searchParams.has('cursor')
        ? HttpResponse.json({ items: [post(9, { authorId: 'u-9', authorUsername: 'cy' })], nextCursor: null, session: 'page-2-session' })
        : HttpResponse.json({ items: firstPage, nextCursor: 'c-1', session: '2026-11-08T12:00:00Z' });
    }),
    http.get(`${BASE}/api/reports/mine`, () => HttpResponse.json({ recipeIds: [], postIds: [], commentIds: [] })),
    http.put(`${BASE}/api/users/u-7/block`, () => new HttpResponse(null, { status: 204 })),
  );
  const user = userEvent.setup();
  renderApp('/feed');
  await waitForFeed();
  expect(requests).toHaveLength(1);

  await user.click(screen.getAllByRole('button', { name: 'More' })[0]);
  await user.click(screen.getByRole('button', { name: 'Block @ana' }));
  await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Block' }));

  expect(await screen.findByText('Caption 9')).toBeInTheDocument();
  expect(requests).toHaveLength(2);
  expect(requests[1].searchParams.get('cursor')).toBe('c-1');
  expect(screen.queryByText('No posts yet. Be the first.')).not.toBeInTheDocument();
  expect(screen.queryByText('Caption 1')).not.toBeInTheDocument();
});

test('emptyLoadedList_withMorePages_showsLoading_notTheEmptyState', async () => {
  // A page left empty (here: only the start post, which is dropped from later pages) while more remain.
  let release!: () => void;
  const gate = new Promise<void>((r) => { release = r; });
  server.use(
    http.get(`${BASE}/api/posts/feed`, async ({ request }) => {
      if (new URL(request.url).searchParams.has('cursor')) {
        await gate;
        return HttpResponse.json({ items: [post(9)], nextCursor: null, session: 'page-2-session' });
      }
      return HttpResponse.json({ items: [], nextCursor: 'c-1', session: '2026-11-08T12:00:00Z' });
    }),
  );
  renderApp('/feed');
  expect(await screen.findByRole('status')).toHaveTextContent('Loading…');
  expect(screen.queryByText('No posts yet. Be the first.')).not.toBeInTheDocument();
  release();
  expect(await screen.findByText('Caption 9')).toBeInTheDocument();
});
