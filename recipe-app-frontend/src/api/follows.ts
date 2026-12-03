import { api, apiVoid } from './client';
import type { Page, UserDisplay } from '@/lib/types';

const userPath = (id: string, tail: string) => `/api/users/${encodeURIComponent(id)}/${tail}`;
const paged = (path: string, page: number): Promise<Page<UserDisplay>> => api(`${path}?page=${page}`);

export const follow = (id: string) => apiVoid(userPath(id, 'follow'), { method: 'PUT' });
export const unfollow = (id: string) => apiVoid(userPath(id, 'follow'), { method: 'DELETE' });
export const block = (id: string) => apiVoid(userPath(id, 'block'), { method: 'PUT' });
export const unblock = (id: string) => apiVoid(userPath(id, 'block'), { method: 'DELETE' });

/** The signed-in user's own lists, 20 a page (the server fixes the size). */
export const getFollowers = (page: number) => paged('/api/users/me/followers', page);
export const getFollowing = (page: number) => paged('/api/users/me/following', page);
export const getBlocked = (page: number) => paged('/api/users/me/blocked', page);
