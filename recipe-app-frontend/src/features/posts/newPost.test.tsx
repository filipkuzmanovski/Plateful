import { http, HttpResponse } from 'msw';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router';
import { QueryClientProvider } from '@tanstack/react-query';
import { server } from '@/test/server';
import { newTestQueryClient, renderApp } from '@/test/utils';
import { AuthProvider } from '@/auth/AuthProvider';
import { pageOf, postFixture, profileFixture, recipeFixture } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';
import { deleteVideoFiles, uploadPoster, uploadVideo } from '@/api/videos';
import { capturePoster, probeVideo } from '@/lib/videoProbe';
import { shrinkVideo } from './shrinkVideo';
import NewPostPage from './NewPostPage';
import EditPostPage from './EditPostPage';

const BASE = 'http://localhost:8080';
const PAUSED = 'Posting is paused while we free up space.';
const DAILY = "You've posted 5 times today. You can post again tomorrow.";
const CANT_SHRINK = "Your browser can't shrink this video. Try a shorter clip or another browser.";

vi.mock('@/api/videos', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/videos')>()),
  uploadVideo: vi.fn(),
  uploadPoster: vi.fn(),
  deleteVideoFiles: vi.fn(async () => {}),
}));
vi.mock('@/lib/videoProbe', () => ({ probeVideo: vi.fn(), capturePoster: vi.fn() }));
vi.mock('./shrinkVideo', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./shrinkVideo')>()),
  shrinkVideo: vi.fn(),
}));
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

const uploadVideoMock = vi.mocked(uploadVideo);
const uploadPosterMock = vi.mocked(uploadPoster);
const deleteMock = vi.mocked(deleteVideoFiles);
const probeMock = vi.mocked(probeVideo);
const posterMock = vi.mocked(capturePoster);
const shrinkMock = vi.mocked(shrinkVideo);

const shrunkFile = new File(['s'], 'a.mp4', { type: 'video/mp4' });

beforeEach(() => {
  for (const m of [uploadVideoMock, uploadPosterMock, deleteMock, probeMock, posterMock, shrinkMock]) m.mockReset();
  deleteMock.mockResolvedValue(undefined);
  probeMock.mockResolvedValue({ playable: true, durationSeconds: 41.2 });
  posterMock.mockResolvedValue(new Blob(['p'], { type: 'image/jpeg' }));
  uploadVideoMock.mockResolvedValue('u-1/clip.mp4');
  uploadPosterMock.mockResolvedValue('u-1/clip.jpg');
  shrinkMock.mockResolvedValue(shrunkFile);
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(profileFixture)),
    http.get(`${BASE}/api/posts/can-post`, () => HttpResponse.json({ allowed: true, reason: null })),
  );
});

function renderPages(route: string) {
  return render(
    <QueryClientProvider client={newTestQueryClient()}>
      <AuthProvider>
        <MemoryRouter initialEntries={[route]}>
          <Routes>
            <Route path="/posts/new" element={<NewPostPage />} />
            <Route path="/posts/:id/edit" element={<EditPostPage />} />
            <Route path="/posts/:id" element={<p>Post page</p>} />
          </Routes>
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

const user = () => userEvent.setup({ applyAccept: false });
const clip = (name = 'a.mov', type = 'video/quicktime') => new File(['x'], name, { type });
const bigClip = (bytes: number) => {
  const f = clip();
  Object.defineProperty(f, 'size', { value: bytes });
  return f;
};
const pick = (file: File) => user().upload(screen.getByLabelText('Add video'), file);
const postButton = () => screen.getByRole('button', { name: 'Post' });

async function pickAndWait(file = clip()) {
  await pick(file);
  await screen.findByRole('img', { name: 'Video poster' });
}

test('routesAreRegisteredAndProtected', async () => {
  renderApp('/posts/new');
  expect(await screen.findByRole('heading', { name: 'New post' })).toBeInTheDocument();
  expectNoEmoji();
});

test('storageFull_showsPausedMessageAndDisablesPicker', async () => {
  server.use(http.get(`${BASE}/api/posts/can-post`, () => HttpResponse.json({ allowed: false, reason: 'storage_full' })));
  renderPages('/posts/new');
  expect(await screen.findByText(PAUSED)).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Add video' })).toBeDisabled();
  expect(screen.getByLabelText('Add video', { selector: 'input' })).toBeDisabled();
});

test('postLimit_showsDailyMessage', async () => {
  server.use(http.get(`${BASE}/api/posts/can-post`, () => HttpResponse.json({ allowed: false, reason: 'post_limit' })));
  renderPages('/posts/new');
  expect(await screen.findByText(DAILY)).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Add video' })).toBeDisabled();
});

test('showsPreparingProgress', async () => {
  let finish: (f: File) => void = () => {};
  shrinkMock.mockImplementation((_file, onProgress) => {
    onProgress(40);
    return new Promise<File>((resolve) => { finish = resolve; });
  });
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  await pick(clip());
  expect(await screen.findByText('Preparing video… 40%')).toBeInTheDocument();
  finish(shrunkFile);
  await screen.findByRole('img', { name: 'Video poster' });
  expect(screen.queryByText(/Preparing video/)).not.toBeInTheDocument();
});

test('uploadsTheShrunkClipWithAYearOfCaching', async () => {
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  await pickAndWait();
  expect(uploadVideoMock).toHaveBeenCalledWith('u-1', shrunkFile, { cacheControl: '31536000', onProgress: expect.any(Function) });
  expect(uploadPosterMock).toHaveBeenCalledWith('u-1', expect.any(Blob), { cacheControl: '31536000' });
});

test('showsUploadPercentageAsBytesGoUp', async () => {
  let finish: (p: string) => void = () => {};
  uploadVideoMock.mockImplementation((_u, _f, options) => {
    options?.onProgress?.(0);
    options?.onProgress?.(42);
    return new Promise<string>((resolve) => { finish = resolve; });
  });
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  await pick(clip());
  expect(await screen.findByText('Uploading video… 42%')).toBeInTheDocument();
  finish('u-1/clip.mp4');
  await screen.findByRole('img', { name: 'Video poster' });
  expect(screen.queryByText(/Uploading video/)).not.toBeInTheDocument();
});

test('unshrinkableOver20MB_isRefusedWithMessage', async () => {
  shrinkMock.mockResolvedValue(null);
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  await pick(bigClip(20_971_521));
  expect(await screen.findByText(CANT_SHRINK)).toBeInTheDocument();
  expect(uploadVideoMock).not.toHaveBeenCalled();
});

test('unshrinkableUnder20MB_uploadsOriginal', async () => {
  shrinkMock.mockResolvedValue(null);
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  const original = bigClip(20_971_520);
  await pickAndWait(original);
  expect(uploadVideoMock).toHaveBeenCalledWith('u-1', original, { cacheControl: '31536000', onProgress: expect.any(Function) });
  expect(screen.queryByText(CANT_SHRINK)).not.toBeInTheDocument();
});

test('captionCounterAt300', async () => {
  renderPages('/posts/new');
  const box = await screen.findByLabelText(/caption/i);
  expect(screen.getByText('0/300')).toBeInTheDocument();
  await userEvent.click(box);
  await userEvent.paste('a'.repeat(305));
  expect(screen.getByText('300/300')).toBeInTheDocument();
  expect(box).toHaveValue('a'.repeat(300));
});

function stubCreate() {
  const state = { body: null as any };
  server.use(
    http.post(`${BASE}/api/posts`, async ({ request }) => {
      state.body = await request.json();
      return HttpResponse.json(postFixture({ id: 'p-new' }), { status: 201 });
    }),
  );
  return state;
}

test('pickRecipe_sendsRecipeId', async () => {
  const state = stubCreate();
  server.use(
    http.get(`${BASE}/api/recipes`, ({ request }) => {
      expect(new URL(request.url).searchParams.get('q')).toBe('pasta');
      return HttpResponse.json(pageOf([recipeFixture({ id: 'r-9', title: 'Pasta Bake' })]));
    }),
  );
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  await pickAndWait();
  await userEvent.type(screen.getByPlaceholderText('Search recipes'), 'pasta');
  await userEvent.click(await screen.findByRole('button', { name: 'Pasta Bake' }));
  expect(screen.getByText('Pasta Bake')).toBeInTheDocument();
  await userEvent.type(screen.getByLabelText(/caption/i), '  Tonight  ');
  await userEvent.click(postButton());
  await screen.findByText('Post page');
  expect(state.body).toEqual({
    caption: 'Tonight',
    recipeId: 'r-9',
    video: { path: 'u-1/clip.mp4', posterPath: 'u-1/clip.jpg', durationSeconds: 42 },
  });
});

async function failCreate(status: number, body: Record<string, unknown>) {
  server.use(http.post(`${BASE}/api/posts`, () => HttpResponse.json({ status, ...body }, { status })));
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  await pickAndWait();
  await userEvent.click(postButton());
  await screen.findByRole('alert');
}

test.each([
  ['post_limit', 429, { detail: 'Too many', code: 'post_limit' }],
  ['storage_full', 507, { detail: 'Full', code: 'storage_full' }],
  ['invalid video', 400, { detail: 'Bad video', errors: { video: 'Not playable' } }],
])('createRefusedFor_%s_deletesUploadedFiles', async (_n, status, body) => {
  await failCreate(status, body);
  expect(deleteMock).toHaveBeenCalledWith(['u-1/clip.mp4', 'u-1/clip.jpg']);
  expect(screen.queryByRole('img', { name: 'Video poster' })).not.toBeInTheDocument();
  expect(postButton()).toBeDisabled();
});

test.each([
  ['invalid_post', 400, { detail: 'Caption is too long.', code: 'invalid_post' }],
  ['invalid_recipe', 400, { detail: 'Recipe not found.', code: 'invalid_recipe' }],
  ['server error', 500, { detail: 'Boom' }],
])('createFailsWith_%s_keepsUploadedFiles', async (_n, status, body) => {
  await failCreate(status, body);
  expect(deleteMock).not.toHaveBeenCalled();
  expect(screen.getByRole('img', { name: 'Video poster' })).toBeInTheDocument();
  expect(postButton()).toBeEnabled();
});

test('createNetworkError_keepsUploadedFiles', async () => {
  server.use(http.post(`${BASE}/api/posts`, () => HttpResponse.error()));
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  await pickAndWait();
  await userEvent.click(postButton());
  await screen.findByRole('alert');
  expect(deleteMock).not.toHaveBeenCalled();
  expect(screen.getByRole('img', { name: 'Video poster' })).toBeInTheDocument();
});

test('createFailsWithPostLimit_showsDailyMessage', async () => {
  server.use(
    http.post(`${BASE}/api/posts`, () =>
      HttpResponse.json({ status: 429, detail: 'Too many', code: 'post_limit' }, { status: 429 }),
    ),
  );
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  await pickAndWait();
  await userEvent.click(postButton());
  expect(await screen.findByRole('alert')).toHaveTextContent(DAILY);
});

test('success_navigatesToPost', async () => {
  stubCreate();
  renderPages('/posts/new');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Add video' })).toBeEnabled());
  await pickAndWait();
  expect(postButton()).toBeEnabled();
  await userEvent.click(postButton());
  expect(await screen.findByText('Post page')).toBeInTheDocument();
  expect(deleteMock).not.toHaveBeenCalled();
});

test('postButtonNeedsAVideo', async () => {
  renderPages('/posts/new');
  await screen.findByRole('heading', { name: 'New post' });
  expect(postButton()).toBeDisabled();
});

test('edit_showsVideoReadOnly_andSavesCaption', async () => {
  let body: any = null;
  server.use(
    http.get(`${BASE}/api/posts/p-1`, () => HttpResponse.json(postFixture({ caption: 'Old', recipeId: 'r-1', recipeTitle: 'Soup' }))),
    http.put(`${BASE}/api/posts/p-1`, async ({ request }) => {
      body = await request.json();
      return HttpResponse.json(postFixture({ caption: 'New' }));
    }),
  );
  renderPages('/posts/p-1/edit');
  const caption = await screen.findByLabelText(/caption/i);
  expect(screen.getByLabelText('Post video')).toBeInTheDocument();
  expect(screen.queryByLabelText('Add video')).not.toBeInTheDocument();
  expect(caption).toHaveValue('Old');
  expect(screen.getByText('Soup')).toBeInTheDocument();
  await userEvent.clear(caption);
  await userEvent.type(caption, 'New');
  await userEvent.click(screen.getByRole('button', { name: 'Save post' }));
  await screen.findByText('Post page');
  expect(body).toEqual({ caption: 'New', recipeId: 'r-1' });
});

test('edit_refusesSomeoneElsesPost', async () => {
  server.use(http.get(`${BASE}/api/posts/p-1`, () => HttpResponse.json(postFixture({ mine: false }))));
  renderPages('/posts/p-1/edit');
  expect(await screen.findByText('You can only edit your own posts.')).toBeInTheDocument();
});
