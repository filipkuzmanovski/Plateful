import type { Notification, NotificationType } from '@/api/notifications';
import { notificationLink, notificationText, relativeTime } from './notificationText';

const make = (type: NotificationType, over: Partial<Notification> = {}, target: Partial<Notification['target']> = {}): Notification => ({
  id: 'n-1', type, createdAt: '2026-12-01T10:00:00Z', read: false,
  actor: { id: 'u-2', username: 'ana', avatarUrl: null }, othersCount: 0,
  target: { kind: 'POST', id: 'p-1', ...target }, ...over,
});

test('every type reads right', () => {
  expect(notificationText(make('FOLLOW'))).toBe('@ana followed you');
  expect(notificationText(make('POST_COMMENT', {}, { excerpt: 'Nice' }))).toBe('@ana commented on your post: Nice');
  expect(notificationText(make('RECIPE_COMMENT', {}, { title: 'Soup', excerpt: 'Nice' }))).toBe('@ana commented on your recipe Soup: Nice');
  expect(notificationText(make('POST_LIKE'))).toBe('@ana liked your post');
  expect(notificationText(make('RECIPE_LIKE', {}, { title: 'Soup' }))).toBe('@ana liked your recipe Soup');
  expect(notificationText(make('RECIPE_RATING', {}, { title: 'Soup' }))).toBe('@ana rated your recipe Soup');
  expect(notificationText(make('COMMENT_LIKE'))).toBe('@ana liked your comment');
});

test('others: singular, plural, none', () => {
  expect(notificationText(make('POST_LIKE', { othersCount: 1 }))).toBe('@ana and 1 other liked your post');
  expect(notificationText(make('POST_LIKE', { othersCount: 3 }))).toBe('@ana and 3 others liked your post');
  expect(notificationText(make('RECIPE_RATING', { othersCount: 3 }, { title: 'Soup' }))).toBe('@ana and 3 others rated your recipe Soup');
});

test('a null username reads Plateful cook', () => {
  expect(notificationText(make('FOLLOW', { actor: { id: 'u-2', username: null, avatarUrl: null } }))).toBe('@Plateful cook followed you');
});

test('links', () => {
  expect(notificationLink(make('FOLLOW', {}, { kind: 'USER', id: 'u-2' }), 'u-1')).toBe('/users/u-2');
  expect(notificationLink(make('FOLLOW', {}, { kind: 'USER', id: 'u-1' }), 'u-1')).toBe('/me');
  expect(notificationLink(make('POST_LIKE'), 'u-1')).toBe('/posts/p-1');
  expect(notificationLink(make('POST_COMMENT', {}, { commentId: 'c-1' }), 'u-1')).toBe('/posts/p-1?comment=c-1');
  expect(notificationLink(make('RECIPE_COMMENT', {}, { kind: 'RECIPE', id: 'r-1', commentId: 'c-1' }), 'u-1')).toBe('/recipes/r-1?comment=c-1');
});

describe('relativeTime', () => {
  const now = new Date('2026-12-06T12:00:00Z');
  test.each([
    ['2026-12-06T11:59:30Z', 'just now'],
    ['2026-12-06T11:55:00Z', '5 min ago'],
    ['2026-12-06T09:00:00Z', '3 h ago'],
    ['2026-12-04T12:00:00Z', '2 d ago'],
    ['2026-11-12T12:00:00Z', '12 Nov'],
    ['2025-11-12T12:00:00Z', '12 Nov 2025'],
  ])('%s -> %s', (iso, expected) => expect(relativeTime(iso, now)).toBe(expected));
});
