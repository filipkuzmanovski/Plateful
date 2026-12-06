import { http, HttpResponse } from 'msw';
import { screen, waitFor, fireEvent } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { renderApp, newTestQueryClient } from '@/test/utils';
import { profileFixture, pageOf } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';

const BASE = 'http://localhost:8080';
const upload = vi.fn();
const remove = vi.fn();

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
    storage: { from: () => ({ upload: (...a: unknown[]) => upload(...a), remove: (...a: unknown[]) => remove(...a) }) },
  },
}));

function handlers(me: object = profileFixture, blocked: object[] = []) {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(me)),
    http.get(`${BASE}/api/users/u-1`, () =>
      HttpResponse.json({ id: 'u-1', username: 'jane_doe', avatarUrl: null, followerCount: 0, followingCount: 0, followedByMe: false, blockedByMe: false })),
    http.get(`${BASE}/api/users/u-1/recipes`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/users/u-1/posts`, () => HttpResponse.json(pageOf([]))),
    http.get(`${BASE}/api/users/me/blocked`, () => HttpResponse.json(pageOf(blocked))),
    http.get(`${BASE}/api/users/username-available`, () => HttpResponse.json({ available: true, reason: null })),
  );
}

async function openSettings() {
  renderApp('/me');
  await userEvent.click(await screen.findByRole('button', { name: 'Edit profile' }));
}

beforeEach(() => {
  upload.mockReset().mockResolvedValue({ error: null });
  remove.mockReset().mockResolvedValue({ data: [], error: null });
  vi.stubGlobal('createImageBitmap', vi.fn(async () => ({ width: 400, height: 300, close() {} })));
  URL.createObjectURL = vi.fn(() => 'blob:x');
  URL.revokeObjectURL = vi.fn();
  const real = document.createElement.bind(document);
  vi.spyOn(document, 'createElement').mockImplementation((tag: string, o?: ElementCreationOptions) => {
    if (tag !== 'canvas') return real(tag, o);
    return {
      width: 0, height: 0,
      getContext: () => ({ drawImage() {} }),
      toBlob: (cb: BlobCallback, type: string) => cb(new Blob(['x'], { type })),
    } as never;
  });
});
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

test('saves username and names with PUT /me', async () => {
  handlers();
  let body: unknown;
  server.use(http.put(`${BASE}/api/users/me`, async ({ request }) => {
    body = await request.json();
    return HttpResponse.json({ ...profileFixture, firstName: 'Janet', username: 'janet_d' });
  }));
  await openSettings();
  expect(screen.getAllByText('Only you and Plateful admins can see your name.')).toHaveLength(2);
  const first = screen.getByLabelText('First name');
  await userEvent.clear(first);
  await userEvent.type(first, 'Janet');
  const user = screen.getByLabelText('Username');
  await userEvent.clear(user);
  await userEvent.type(user, 'janet_d');
  const save = screen.getByRole('button', { name: 'Save profile' });
  await waitFor(() => expect(save).toBeEnabled());
  await userEvent.click(save);
  await waitFor(() => expect(body).toEqual({ firstName: 'Janet', lastName: 'Doe', username: 'janet_d' }));
  expectNoEmoji();
});

test('changing only the capitals of my own name is allowed and saved as typed', async () => {
  handlers();
  let body: unknown;
  server.use(
    http.get(`${BASE}/api/users/username-available`, () => HttpResponse.json({ available: false, reason: 'taken' })),
    http.put(`${BASE}/api/users/me`, async ({ request }) => {
      body = await request.json();
      return HttpResponse.json({ ...profileFixture, username: 'Jane_Doe' });
    }),
  );
  await openSettings();
  const user = screen.getByLabelText('Username');
  await userEvent.clear(user);
  await userEvent.type(user, 'Jane_Doe');
  expect(user).toHaveValue('Jane_Doe');
  expect(screen.queryByText('That username is taken.')).not.toBeInTheDocument();
  const save = screen.getByRole('button', { name: 'Save profile' });
  await waitFor(() => expect(save).toBeEnabled());
  await userEvent.click(save);
  await waitFor(() => expect(body).toEqual({ firstName: 'Jane', lastName: 'Doe', username: 'Jane_Doe' }));
});

test('Remove photo calls DELETE /me/avatar', async () => {
  handlers({ ...profileFixture, avatarUrl: 'https://x/a.webp' });
  let deleted = 0;
  server.use(http.delete(`${BASE}/api/users/me/avatar`, () => { deleted += 1; return HttpResponse.json(profileFixture); }));
  await openSettings();
  await userEvent.click(await screen.findByRole('button', { name: 'Remove photo' }));
  await waitFor(() => expect(deleted).toBe(1));
  await waitFor(() => expect(screen.queryByRole('button', { name: 'Remove photo' })).not.toBeInTheDocument());
});

test('rejects a non-image file before cropping', async () => {
  handlers();
  await openSettings();
  const input = screen.getByLabelText('Choose a photo');
  fireEvent.change(input, { target: { files: [new File(['x'], 'a.pdf', { type: 'application/pdf' })] } });
  expect(await screen.findByText('Please choose an image file.')).toBeInTheDocument();
  expect(screen.queryByRole('group', { name: /Crop area/ })).not.toBeInTheDocument();
});

async function pickImage() {
  fireEvent.change(screen.getByLabelText('Choose a photo'), { target: { files: [new File(['x'], 'a.png', { type: 'image/png' })] } });
  return screen.findByRole('group', { name: /Crop area/ });
}

test('crop moves with arrow keys, Save uploads then PUTs the path', async () => {
  handlers();
  let body: { path: string } | undefined;
  server.use(http.put(`${BASE}/api/users/me/avatar`, async ({ request }) => {
    body = (await request.json()) as { path: string };
    return HttpResponse.json({ ...profileFixture, avatarUrl: 'https://x/a.webp' });
  }));
  await openSettings();
  const crop = await pickImage();
  expect(crop).toHaveAttribute('tabindex', '0');
  const before = (crop as HTMLElement).style.left;
  crop.focus();
  await userEvent.keyboard('{ArrowLeft}');
  expect((crop as HTMLElement).style.left).not.toBe(before);
  await userEvent.click(screen.getByRole('button', { name: 'Save photo' }));
  await waitFor(() => expect(body).toBeDefined());
  expect(body!.path).toMatch(/^u-1\/[0-9a-f-]{36}\.webp$/);
  expect(upload.mock.calls[0][0]).toBe(body!.path);
  expect(remove).not.toHaveBeenCalled();
});

test('storage full shows the paused message and deletes the uploaded file', async () => {
  handlers();
  server.use(http.put(`${BASE}/api/users/me/avatar`, () =>
    HttpResponse.json({ status: 507, detail: 'Photo uploads are paused while we free up space.', code: 'storage_full' }, { status: 507 })));
  await openSettings();
  await pickImage();
  await userEvent.click(screen.getByRole('button', { name: 'Save photo' }));
  expect(await screen.findByText('Photo uploads are paused while we free up space.')).toBeInTheDocument();
  await waitFor(() => expect(remove).toHaveBeenCalledTimes(1));
  expect((remove.mock.calls[0][0] as string[])[0]).toMatch(/^u-1\//);
});

test('blocked list: empty state', async () => {
  handlers();
  await openSettings();
  expect(await screen.findByText("You haven't blocked anyone.")).toBeInTheDocument();
  expectNoEmoji();
});

test('Unblock removes the row', async () => {
  handlers(profileFixture, [{ id: 'u-9', username: 'sam', avatarUrl: null }]);
  let deleted = 0;
  server.use(http.delete(`${BASE}/api/users/u-9/block`, () => { deleted += 1; return new HttpResponse(null, { status: 204 }); }));
  await openSettings();
  await userEvent.click(await screen.findByRole('button', { name: 'Unblock @sam' }));
  await waitFor(() => expect(deleted).toBe(1));
  expect(await screen.findByText("You haven't blocked anyone.")).toBeInTheDocument();
});

test('Unblock refreshes the feed, posts and recipes as well as the person', async () => {
  handlers(profileFixture, [{ id: 'u-9', username: 'sam', avatarUrl: null }]);
  server.use(http.delete(`${BASE}/api/users/u-9/block`, () => new HttpResponse(null, { status: 204 })));
  const qc = newTestQueryClient();
  const spy = vi.spyOn(qc, 'invalidateQueries');
  renderApp('/me', qc);
  await userEvent.click(await screen.findByRole('button', { name: 'Edit profile' }));
  await userEvent.click(await screen.findByRole('button', { name: 'Unblock @sam' }));
  await waitFor(() => {
    const keys = spy.mock.calls.map((c) => JSON.stringify((c[0] as { queryKey: unknown }).queryKey));
    for (const k of [['user', 'u-9'], ['user', 'u-1'], ['feed'], ['userPosts'], ['userRecipes']]) {
      expect(keys).toContain(JSON.stringify(k));
    }
  });
});
