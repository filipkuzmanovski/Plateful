import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';

const emptyPage = { content: [], page: { size: 12, number: 0, totalElements: 0, totalPages: 0 } };

// Individual tests register handlers with server.use(...). The defaults: the home page's "Today's meals"
// strip asks for the meals of any signed-in user, every recipe card asks for the liked ids, and most tests
// don't care.
export const server = setupServer(
  http.get('http://localhost:8080/api/users/me/daily-meals', () => HttpResponse.json({ status: 'unavailable' })),
  http.get('http://localhost:8080/api/users/me/likes/ids', () => HttpResponse.json([])),
  // The username field's live check: every name is free unless a test says otherwise.
  http.get('http://localhost:8080/api/users/username-available', () => HttpResponse.json({ available: true, reason: null })),
  // The profile and Saved views list posts; most tests have none.
  http.get('http://localhost:8080/api/users/me/saved-posts', () => HttpResponse.json(emptyPage)),
  // The header bell asks for the unread count of any signed-in user.
  http.get('http://localhost:8080/api/notifications/unread-count', () => HttpResponse.json({ count: 0 })),
  http.get('http://localhost:8080/api/users/:id/posts', () => HttpResponse.json(emptyPage)),
);
