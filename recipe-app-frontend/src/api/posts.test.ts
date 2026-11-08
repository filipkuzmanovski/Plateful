import { http, HttpResponse } from 'msw';
import { server } from '@/test/server';
import { postFixture, pageOf, commentFixture } from '@/test/fixtures';
import {
  addPostComment, canPost, createPost, deletePost, getFeed, getMyPostReactions, getPost, getPostComments,
  getSavedPosts, getUserPosts, likePost, recordView, savePost, unlikePost, unsavePost, updatePost,
} from './posts';

vi.mock('@/auth/supabaseClient', () => ({
  supabase: { auth: { getSession: async () => ({ data: { session: { access_token: 't' } } }), signOut: async () => {} } },
}));

const BASE = 'http://localhost:8080';

test('getFeed_firstPageSendsNoParams_laterPagesSendSessionAndCursor', async () => {
  const urls: string[] = [];
  server.use(
    http.get(`${BASE}/api/posts/feed`, ({ request }) => {
      urls.push(new URL(request.url).search);
      return HttpResponse.json({ items: [postFixture()], nextCursor: 'c1', session: '2026-11-08T10:00:00+01:00' });
    }),
  );
  const first = await getFeed(null, null);
  expect(first.session).toBe('2026-11-08T10:00:00+01:00');
  await getFeed(first.session, first.nextCursor);
  expect(urls[0]).toBe('');
  const second = new URLSearchParams(urls[1]);
  expect(second.get('session')).toBe('2026-11-08T10:00:00+01:00');
  expect(second.get('cursor')).toBe('c1');
});

test('writesUseTheRightVerbsAndPaths', async () => {
  const seen: string[] = [];
  const bodies: unknown[] = [];
  server.use(
    http.all(`${BASE}/api/*`, async ({ request }) => {
      const path = new URL(request.url).pathname;
      seen.push(`${request.method} ${path}`);
      if (request.method === 'POST' || (request.method === 'PUT' && path === '/api/posts/p-1')) {
        bodies.push(await request.json());
      }
      if (request.method === 'GET') return HttpResponse.json({ allowed: true, reason: null });
      if (request.method === 'DELETE' || /\/(view|like|save)$/.test(path)) return new HttpResponse(null, { status: 204 });
      return HttpResponse.json(postFixture());
    }),
  );
  const video = { path: 'u/a.mp4', posterPath: 'u/a.jpg', durationSeconds: 9 };
  await createPost({ caption: 'hi', recipeId: null, video });
  await updatePost('p-1', { caption: 'yo', recipeId: 'r-1' });
  await deletePost('p-1');
  await recordView('p-1');
  await likePost('p-1');
  await unlikePost('p-1');
  await savePost('p-1');
  await unsavePost('p-1');
  expect(await canPost()).toEqual({ allowed: true, reason: null });
  expect(seen).toEqual([
    'POST /api/posts', 'PUT /api/posts/p-1', 'DELETE /api/posts/p-1', 'PUT /api/posts/p-1/view',
    'PUT /api/posts/p-1/like', 'DELETE /api/posts/p-1/like', 'PUT /api/posts/p-1/save', 'DELETE /api/posts/p-1/save',
    'GET /api/posts/can-post',
  ]);
  expect(bodies[0]).toEqual({ caption: 'hi', recipeId: null, video });
  expect(bodies[1]).toEqual({ caption: 'yo', recipeId: 'r-1' });
});

test('readsPostPagesAndComments', async () => {
  const urls: string[] = [];
  server.use(
    http.get(`${BASE}/api/posts/p-1`, () => HttpResponse.json(postFixture())),
    http.get(`${BASE}/api/users/me/saved-posts`, ({ request }) => { urls.push(request.url); return HttpResponse.json(pageOf([postFixture()])); }),
    http.get(`${BASE}/api/users/u-1/posts`, ({ request }) => { urls.push(request.url); return HttpResponse.json(pageOf([postFixture()])); }),
    http.get(`${BASE}/api/posts/p-1/comments`, ({ request }) => { urls.push(request.url); return HttpResponse.json(pageOf([commentFixture()])); }),
    http.post(`${BASE}/api/posts/p-1/comments`, async ({ request }) => {
      expect(await request.json()).toEqual({ body: 'Nice' });
      return HttpResponse.json(commentFixture({ body: 'Nice' }), { status: 201 });
    }),
    http.get(`${BASE}/api/posts/p-1/comments/reactions/me`, () => HttpResponse.json({ 'c-1': true })),
  );
  expect((await getPost('p-1')).id).toBe('p-1');
  await getSavedPosts(2);
  await getUserPosts('u-1', 0);
  await getPostComments('p-1', 1);
  expect((await addPostComment('p-1', 'Nice')).body).toBe('Nice');
  expect(await getMyPostReactions('p-1')).toEqual({ 'c-1': true });
  expect(urls[0]).toContain('page=2');
  expect(urls[1]).toContain('page=0');
  expect(urls[2]).toContain('page=1');
});
