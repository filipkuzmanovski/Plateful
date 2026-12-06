import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/server';
import { renderApp } from '@/test/utils';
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

test('taken name shows the message and disables Save', async () => {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json({ ...profileFixture, username: null })),
    http.get(`${BASE}/api/users/username-available`, () => HttpResponse.json({ available: false, reason: 'taken' })),
  );
  renderApp('/choose-username');
  await userEvent.type(await screen.findByLabelText('Username'), 'Chef.Anna');
  expect(screen.getByLabelText('Username')).toHaveValue('Chef.Anna'); // keeps the capitals as typed
  expect(await screen.findByText('That username is taken.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
  expectNoEmoji();
});

test('a malformed name shows the format message without asking the server', async () => {
  let asked = 0;
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json({ ...profileFixture, username: null })),
    http.get(`${BASE}/api/users/username-available`, () => { asked++; return HttpResponse.json({ available: true, reason: null }); }),
  );
  renderApp('/choose-username');
  await userEvent.type(await screen.findByLabelText('Username'), 'ab');
  expect(await screen.findByText('3 to 20 characters: letters, numbers, dots and underscores.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
  expect(asked).toBe(0);
});

test('a reserved name shows its message', async () => {
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json({ ...profileFixture, username: null })),
    http.get(`${BASE}/api/users/username-available`, () => HttpResponse.json({ available: false, reason: 'reserved' })),
  );
  renderApp('/choose-username');
  await userEvent.type(await screen.findByLabelText('Username'), 'admin');
  expect(await screen.findByText("That username isn't available.")).toBeInTheDocument();
});

test('complete-profile sends the username with the names', async () => {
  let body: unknown;
  server.use(
    http.get(`${BASE}/api/users/me`, () => HttpResponse.json({ status: 404, detail: 'User not found' }, { status: 404 })),
    http.post(`${BASE}/api/users/me`, async ({ request }) => {
      body = await request.json();
      return HttpResponse.json({ ...profileFixture, username: 'jane_doe', hasPreferences: false });
    }),
  );
  renderApp('/complete-profile');
  await userEvent.type(await screen.findByLabelText('First name'), 'Jane');
  await userEvent.type(screen.getByLabelText('Last name'), 'Doe');
  await userEvent.type(screen.getByLabelText('Username'), 'jane_doe');
  expect(screen.getByText(/Your real name stays private\./)).toBeInTheDocument();
  const save = screen.getByRole('button', { name: 'Save' });
  await waitFor(() => expect(save).toBeEnabled());
  await userEvent.click(save);
  await waitFor(() => expect(body).toEqual({ firstName: 'Jane', lastName: 'Doe', username: 'jane_doe' }));
  expectNoEmoji();
});
