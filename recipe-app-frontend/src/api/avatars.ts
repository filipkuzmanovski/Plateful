import { supabase } from '@/auth/supabaseClient';

export const AVATAR_BUCKET = 'avatars';

/** Uploads a cropped photo to avatars/{userId}/{uuid}.webp|jpg and returns the path the backend validates. */
export async function uploadAvatar(userId: string, blob: Blob): Promise<string> {
  const ext = blob.type === 'image/webp' ? 'webp' : 'jpg';
  const path = `${userId}/${crypto.randomUUID()}.${ext}`;
  const { error } = await supabase.storage
    .from(AVATAR_BUCKET)
    .upload(path, blob, { contentType: ext === 'webp' ? 'image/webp' : 'image/jpeg', upsert: false });
  if (error) throw new Error(error.message);
  return path;
}

// Best-effort cleanup: a failed delete must never break the user's flow.
export async function deleteAvatarFiles(paths: string[]): Promise<void> {
  if (paths.length === 0) return;
  try {
    const { error } = await supabase.storage.from(AVATAR_BUCKET).remove(paths);
    if (error) console.warn('Could not delete avatar files', error.message);
  } catch (e) {
    console.warn('Could not delete avatar files', e);
  }
}
