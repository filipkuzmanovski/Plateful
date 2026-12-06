import { supabase } from '@/auth/supabaseClient';

export const VIDEO_BUCKET = 'recipe-videos';
export const MAX_VIDEO_BYTES = 52_428_800;
export const MAX_VIDEO_SECONDS = 60;
export const ACCEPTED_VIDEO_TYPES = ['video/mp4', 'video/webm', 'video/quicktime'];

const EXTENSIONS: Record<string, 'mp4' | 'webm' | 'mov'> = {
  'video/mp4': 'mp4',
  'video/webm': 'webm',
  'video/quicktime': 'mov',
};

// Same fallback as supabaseClient.ts, so build and parse always round-trip.
const SUPABASE_URL: string = (import.meta.env.VITE_SUPABASE_URL ?? 'http://localhost:54321').replace(/\/+$/, '');
const PUBLIC_MARKER = `/storage/v1/object/public/${VIDEO_BUCKET}/`;

export const publicVideoUrl = (path: string): string => `${SUPABASE_URL}${PUBLIC_MARKER}${path}`;

// Host-independent on purpose: the backend builds URLs from its own base-url property, which may
// differ from VITE_SUPABASE_URL (custom domain, staging). A mismatch must not hide a recipe's video.
export function pathFromPublicVideoUrl(url: string): string | null {
  const i = url.indexOf(PUBLIC_MARKER);
  return i === -1 ? null : url.slice(i + PUBLIC_MARKER.length);
}

/**
 * Options for an upload. Without `cacheControl` the file keeps storage's default cache lifetime (recipe videos).
 * With `onProgress` the upload reports whole percentages (0 to 100) as bytes go up; the storage client's own
 * `upload` has no progress callback, so those uploads use a signed upload URL and an XMLHttpRequest instead.
 */
export interface UploadOptions { cacheControl?: string; onProgress?: (pct: number) => void }

const ANON_KEY: string = import.meta.env.VITE_SUPABASE_ANON_KEY ?? 'test-anon-key';
const DEFAULT_CACHE_CONTROL = '3600'; // storage-js default

/**
 * Same request as storage-js `uploadToSignedUrl` (multipart body with cacheControl, x-upsert false), sent with
 * XMLHttpRequest so `upload.onprogress` can report bytes. The signed token is minted for the signed-in user's
 * own session, so the bucket's insert policy still applies; no service-role key is involved.
 */
function xhrPut(url: string, body: Blob, cacheControl: string, accessToken: string, onProgress: (pct: number) => void): Promise<void> {
  return new Promise((resolve, reject) => {
    const form = new FormData();
    form.append('cacheControl', cacheControl);
    form.append('', body);
    const xhr = new XMLHttpRequest();
    xhr.open('PUT', url);
    xhr.setRequestHeader('apikey', ANON_KEY);
    xhr.setRequestHeader('Authorization', `Bearer ${accessToken}`);
    xhr.setRequestHeader('x-upsert', 'false');
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable && e.total > 0) onProgress(Math.min(100, Math.floor((e.loaded / e.total) * 100)));
    };
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        onProgress(100);
        resolve();
        return;
      }
      let message = `Upload failed (${xhr.status})`;
      try {
        const parsed = JSON.parse(xhr.responseText) as { message?: string; error?: string };
        message = parsed.message ?? parsed.error ?? message;
      } catch { /* keep the generic message */ }
      reject(new Error(message));
    };
    xhr.onerror = () => reject(new Error('Network error while uploading'));
    xhr.onabort = () => reject(new Error('Upload aborted'));
    xhr.send(form);
  });
}

async function put(path: string, body: Blob, contentType: string, options: UploadOptions): Promise<string> {
  const bucket = supabase.storage.from(VIDEO_BUCKET);
  if (options.onProgress) {
    const { data: signed, error } = await bucket.createSignedUploadUrl(path);
    if (error) throw new Error(error.message);
    const { data: session } = await supabase.auth.getSession();
    options.onProgress(0);
    await xhrPut(signed.signedUrl, body, options.cacheControl ?? DEFAULT_CACHE_CONTROL, session.session?.access_token ?? ANON_KEY, options.onProgress);
    return path;
  }
  const { error } = await bucket.upload(path, body, {
    contentType,
    upsert: false,
    ...(options.cacheControl ? { cacheControl: options.cacheControl } : {}),
  });
  if (error) throw new Error(error.message);
  return path;
}

export async function uploadVideo(userId: string, file: File, options: UploadOptions = {}): Promise<string> {
  const ext = EXTENSIONS[file.type];
  if (!ext) throw new Error(`Unsupported video type: ${file.type}`);
  return put(`${userId}/${crypto.randomUUID()}.${ext}`, file, file.type, options);
}

export function uploadPoster(userId: string, blob: Blob, options: UploadOptions = {}): Promise<string> {
  return put(`${userId}/${crypto.randomUUID()}.jpg`, blob, 'image/jpeg', options);
}

// Best-effort cleanup: a failed delete must never break the user's flow.
export async function deleteVideoFiles(paths: string[]): Promise<void> {
  if (paths.length === 0) return;
  try {
    const { data, error } = await supabase.storage.from(VIDEO_BUCKET).remove(paths);
    if (error) console.warn('Could not delete video files', error.message);
    // Storage answers { data: [] } with no error when a policy hides the rows (e.g. a missing SELECT policy).
    else if (!data || data.length !== paths.length) {
      console.warn(`Storage removed ${data?.length ?? 0} of ${paths.length} video files`);
    }
  } catch (e) {
    console.warn('Could not delete video files', e);
  }
}
