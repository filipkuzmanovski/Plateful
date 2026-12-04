import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { renderApp } from '@/test/utils';
import { api } from '@/api/client';
import { pageOf, profileFixture } from '@/test/fixtures';
import { expectNoEmoji } from '@/test/noEmoji';

const BASE = 'http://localhost:8080';

const mocks = vi.hoisted(() => ({ session: null as unknown }));

vi.mock('@/auth/supabaseClient', () => ({
  supabase: {
    auth: {
      getSession: async () => ({ data: { session: mocks.session } }),
      onAuthStateChange: () => ({ data: { subscription: { unsubscribe() {} } } }),
      signOut: async () => {},
    },
  },
}));

beforeEach(() => {
  mocks.session = { access_token: 't', user: { id: 'u-1', email: 'jane@example.com' } };
  server.use(http.get(`${BASE}/api/recipes`, () => HttpResponse.json(pageOf([]))));
});

test('a profile without a username is sent to choose-username from a public page', async () => {
  server.use(http.get(`${BASE}/api/users/me`, () => HttpResponse.json({ ...profileFixture, username: null })));
  renderApp('/');
  expect(await screen.findByRole('heading', { name: 'Pick a username.' })).toBeInTheDocument();
  expect(screen.getByText(/Your real name stays private\./)).toBeInTheDocument();
  expectNoEmoji();
});

test('it wins over needs-preferences, and saving returns to the original page', async () => {
  let me: Record<string, unknown> = { ...profileFixture, username: null, hasPreferences: false };
  let body: unknown;
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(me as never)),
    http.put(`${BASE}/api/users/me`, async ({ request }) => {
      body = await request.json();
      me = { ...profileFixture, username: 'jane_doe' };
      return HttpResponse.json(me as never);
    }),
  );
  renderApp('/me');
  const input = await screen.findByLabelText('Username');
  await userEvent.type(input, 'jane_doe');
  const save = screen.getByRole('button', { name: 'Save' });
  await waitFor(() => expect(save).toBeEnabled());
  await userEvent.click(save);
  expect(await screen.findByRole('button', { name: 'Edit profile' })).toBeInTheDocument(); // back on /me
  expect(body).toEqual({ firstName: 'Jane', lastName: 'Doe', username: 'jane_doe' });
});

test('a 403 username_required answer re-reads the profile and redirects', async () => {
  let me: Record<string, unknown> = { ...profileFixture };
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json(me as never)),
    http.post(`${BASE}/api/posts`, () =>
      HttpResponse.json({ status: 403, detail: 'Pick a username first.', code: 'username_required' }, { status: 403 })),
  );
  renderApp('/about');
  await screen.findByRole('heading', { name: /about/i });
  me = { ...profileFixture, username: null };
  await expect(api('/api/posts', { method: 'POST', body: '{}' })).rejects.toMatchObject({ code: 'username_required' });
  expect(await screen.findByRole('heading', { name: 'Pick a username.' })).toBeInTheDocument();
});
