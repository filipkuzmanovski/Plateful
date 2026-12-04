import { api, apiVoid } from './client';
import type { CommentDisplay, Page, RecipeVideoInput } from '@/lib/types';

/** Mirrors the backend's PostDto. `recipeId`/`recipeTitle` are null unless the linked recipe is live. */
export interface Post {
  id: string;
  caption: string | null;
  videoUrl: string;
  posterUrl: string;
  durationSeconds: number;
  authorId: string;
  authorUsername: string | null;
  authorAvatarUrl: string | null;
  postedAt: string;
  likeCount: number;
  commentCount: number;
  likedByMe: boolean;
  savedByMe: boolean;
  recipeId: string | null;
  recipeTitle: string | null;
  mine: boolean;
  /** True only for the author or an admin looking at a hidden post. */
  hidden: boolean;
  /** The signed-in viewer follows the author; always false signed out and on your own posts. */
  authorFollowedByMe: boolean;
}

export type CanPostReason = 'storage_full' | 'post_limit';
export interface CanPost { allowed: boolean; reason: CanPostReason | null }

export interface PostCreate { caption: string | null; recipeId: string | null; video: RecipeVideoInput }
export interface PostUpdate { caption: string | null; recipeId: string | null }

export interface FeedPage { items: Post[]; nextCursor: string | null; session: string }

export const POST_PAGE_SIZE = 12;

export const createPost = (dto: PostCreate) =>
  api<Post>('/api/posts', { method: 'POST', body: JSON.stringify(dto) });
export const updatePost = (id: string, dto: PostUpdate) =>
  api<Post>(`/api/posts/${id}`, { method: 'PUT', body: JSON.stringify(dto) });
export const deletePost = (id: string) => apiVoid(`/api/posts/${id}`, { method: 'DELETE' });
export const getPost = (id: string) => api<Post>(`/api/posts/${id}`);
export const canPost = () => api<CanPost>('/api/posts/can-post');

/**
 * First page: pass `null` for both. Later pages send back the `session` the first page returned. `following`
 * limits it to people the viewer follows (signed in only).
 */
export function getFeed(session: string | null, cursor: string | null, following = false): Promise<FeedPage> {
  const params = new URLSearchParams();
  if (session) params.set('session', session);
  if (cursor) params.set('cursor', cursor);
  if (following) params.set('following', 'true');
  const query = params.toString();
  return api(`/api/posts/feed${query ? `?${query}` : ''}`);
}

export const recordView = (id: string) => apiVoid(`/api/posts/${id}/view`, { method: 'PUT' });
export const likePost = (id: string) => apiVoid(`/api/posts/${id}/like`, { method: 'PUT' });
export const unlikePost = (id: string) => apiVoid(`/api/posts/${id}/like`, { method: 'DELETE' });
export const savePost = (id: string) => apiVoid(`/api/posts/${id}/save`, { method: 'PUT' });
export const unsavePost = (id: string) => apiVoid(`/api/posts/${id}/save`, { method: 'DELETE' });

const pageQuery = (page: number, size: number) => new URLSearchParams({ page: String(page), size: String(size) });

export const getSavedPosts = (page: number, size: number = POST_PAGE_SIZE): Promise<Page<Post>> =>
  api(`/api/users/me/saved-posts?${pageQuery(page, size)}`);
export const getUserPosts = (userId: string, page: number, size: number = POST_PAGE_SIZE): Promise<Page<Post>> =>
  api(`/api/users/${userId}/posts?${pageQuery(page, size)}`);

export const getPostComments = (postId: string, page: number) =>
  api<Page<CommentDisplay>>(`/api/posts/${postId}/comments?page=${page}&size=10`);
export const addPostComment = (postId: string, body: string) =>
  api<CommentDisplay>(`/api/posts/${postId}/comments`, { method: 'POST', body: JSON.stringify({ body }) });
/** The signed-in user's reactions on a post's comments: commentId -> isLike (absent = none). */
export const getMyPostReactions = (postId: string) =>
  api<Record<string, boolean>>(`/api/posts/${postId}/comments/reactions/me`);
