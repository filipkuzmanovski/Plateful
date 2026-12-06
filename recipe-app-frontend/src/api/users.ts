import { api } from './client';
import type { MyProfile, Page, Profile, RecipeDisplay, UserDisplay } from '@/lib/types';
import { PAGE_SIZE } from './recipes';

export interface Names { firstName: string; lastName: string; username: string; }
export interface UsernameCheck { available: boolean; reason: 'format' | 'reserved' | 'taken' | null; }

export const checkUsername = (username: string) =>
  api<UsernameCheck>(`/api/users/username-available?username=${encodeURIComponent(username)}`);

export const getMe = () => api<MyProfile>('/api/users/me');
export const createMe = (names: Names) =>
  api<MyProfile>('/api/users/me', { method: 'POST', body: JSON.stringify(names) });
export const updateMe = (names: Names) =>
  api<MyProfile>('/api/users/me', { method: 'PUT', body: JSON.stringify(names) });
export const setAvatar = (path: string) =>
  api<MyProfile>('/api/users/me/avatar', { method: 'PUT', body: JSON.stringify({ path }) });
export const removeAvatar = () => api<MyProfile>('/api/users/me/avatar', { method: 'DELETE' });
export const getUser = (id: string) => api<Profile>(`/api/users/${id}`);
export const getUserRecipes = (id: string, page: number) =>
  api<Page<RecipeDisplay>>(
    `/api/users/${id}/recipes?page=${page}&size=${PAGE_SIZE}&sort=createdAt,desc&sort=id,asc`,
  );

export interface UserSearchResult extends UserDisplay { followerCount: number; }
/** People whose username contains the query (1 to 20 characters), at most 20, best match first. */
export const searchUsers = (q: string) =>
  api<UserSearchResult[]>(`/api/users/search?q=${encodeURIComponent(q)}`);
