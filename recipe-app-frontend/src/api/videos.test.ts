import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const upload = vi.fn();
const remove = vi.fn();
const createSignedUploadUrl = vi.fn();
const getSession = vi.fn();
const from = vi.fn((_bucket: string) => ({ upload, remove, createSignedUploadUrl }));

vi.mock('@/auth/supabaseClient', () => ({
  supabase: { storage: { from: (b: string) => from(b) }, auth: { getSession: () => getSession() } },
}));

import {
  ACCEPTED_VIDEO_TYPES, MAX_VIDEO_BYTES, MAX_VIDEO_SECONDS, VIDEO_BUCKET,
  deleteVideoFiles, pathFromPublicVideoUrl, publicVideoUrl, uploadPoster, uploadVideo,
} from './videos';

beforeEach(() => { upload.mockReset(); remove.mockReset(); from.mockClear(); });
afterEach(() => { vi.restoreAllMocks(); });

describe('constants', () => {
  it('match the bucket rules', () => {
    expect(VIDEO_BUCKET).toBe('recipe-videos');
    expect(MAX_VIDEO_BYTES).toBe(52_428_800);
    expect(MAX_VIDEO_SECONDS).toBe(60);
    expect(ACCEPTED_VIDEO_TYPES).toEqual(['video/mp4', 'video/webm', 'video/quicktime']);
  });
});

describe('public URLs', () => {
  it('builds the public storage URL and round-trips the path', () => {
    const url = publicVideoUrl('u/x.mp4');
    expect(url).toMatch(/\/storage\/v1\/object\/public\/recipe-videos\/u\/x\.mp4$/);
    expect(pathFromPublicVideoUrl(url)).toBe('u/x.mp4');
  });
  it('parses the path from a foreign host', () => {
    expect(pathFromPublicVideoUrl('https://other.host/storage/v1/object/public/recipe-videos/u/a.jpg')).toBe('u/a.jpg');
  });
  it('returns null for URLs outside the bucket', () => {
    expect(pathFromPublicVideoUrl('https://img.spoonacular.com/a.jpg')).toBeNull();
    expect(pathFromPublicVideoUrl('https://h/storage/v1/object/public/recipe-photos/u/a.jpg')).toBeNull();
  });
});

describe('uploadVideo', () => {
  it.each([
    ['video/mp4', 'mp4'],
    ['video/webm', 'webm'],
    ['video/quicktime', 'mov'],
  ])('puts a %s clip in the user folder as .%s', async (type, ext) => {
    upload.mockResolvedValue({ data: {}, error: null });
    const file = new File(['x'], 'clip.bin', { type });
    const path = await uploadVideo('u', file);
    expect(path).toMatch(new RegExp(`^u/[0-9a-f-]{36}\.${ext}$`));
    expect(from).toHaveBeenCalledWith('recipe-videos');
    expect(upload).toHaveBeenCalledWith(path, file, { contentType: type, upsert: false });
  });
  it('throws an Error with the storage message on failure', async () => {
    upload.mockResolvedValue({ data: null, error: { message: 'Payload too large' } });
    await expect(uploadVideo('u', new File(['x'], 'c.mp4', { type: 'video/mp4' }))).rejects.toThrow('Payload too large');
  });
  it('rejects a type it cannot name an extension for, without uploading', async () => {
    await expect(uploadVideo('u', new File(['x'], 'c.avi', { type: 'video/x-msvideo' }))).rejects.toThrow();
    expect(upload).not.toHaveBeenCalled();
  });
});

describe('uploadPoster', () => {
  it('uploads a JPEG to {userId}/{uuid}.jpg', async () => {
    upload.mockResolvedValue({ data: {}, error: null });
    const blob = new Blob(['x'], { type: 'image/jpeg' });
    const path = await uploadPoster('u', blob);
    expect(path).toMatch(/^u\/[0-9a-f-]{36}\.jpg$/);
    expect(from).toHaveBeenCalledWith('recipe-videos');
    expect(upload).toHaveBeenCalledWith(path, blob, { contentType: 'image/jpeg', upsert: false });
  });
  it('throws an Error with the storage message on failure', async () => {
    upload.mockResolvedValue({ data: null, error: { message: 'denied' } });
    await expect(uploadPoster('u', new Blob(['x'], { type: 'image/jpeg' }))).rejects.toThrow('denied');
  });
});

describe('deleteVideoFiles', () => {
  it('does nothing for an empty list', async () => {
    await deleteVideoFiles([]);
    expect(remove).not.toHaveBeenCalled();
  });
  it('removes the given paths from the video bucket', async () => {
    remove.mockResolvedValue({ data: [{ name: 'u/a.mp4' }, { name: 'u/a.jpg' }], error: null });
    await deleteVideoFiles(['u/a.mp4', 'u/a.jpg']);
    expect(from).toHaveBeenCalledWith('recipe-videos');
    expect(remove).toHaveBeenCalledWith(['u/a.mp4', 'u/a.jpg']);
  });
  it('warns when storage removed fewer files than requested', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
    remove.mockResolvedValue({ data: [], error: null });
    await expect(deleteVideoFiles(['u/a.mp4'])).resolves.toBeUndefined();
    expect(warn).toHaveBeenCalledTimes(1);
  });
  it('warns and never throws on failure', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
    remove.mockResolvedValue({ data: null, error: { message: 'nope' } });
    await expect(deleteVideoFiles(['u/a.mp4'])).resolves.toBeUndefined();
    remove.mockRejectedValue(new Error('network'));
    await expect(deleteVideoFiles(['u/a.mp4'])).resolves.toBeUndefined();
    expect(warn).toHaveBeenCalledTimes(2);
  });
});

describe('cacheControl option', () => {
  it('is passed to storage for a clip and a poster when given', async () => {
    upload.mockResolvedValue({ data: {}, error: null });
    await uploadVideo('u', new File(['x'], 'c.mp4', { type: 'video/mp4' }), { cacheControl: '31536000' });
    await uploadPoster('u', new Blob(['p']), { cacheControl: '31536000' });
    expect(upload.mock.calls[0][2]).toEqual({ contentType: 'video/mp4', upsert: false, cacheControl: '31536000' });
    expect(upload.mock.calls[1][2]).toEqual({ contentType: 'image/jpeg', upsert: false, cacheControl: '31536000' });
  });
});

describe('upload progress', () => {
  class FakeXhr {
    static last: FakeXhr;
    upload: { onprogress: ((e: { lengthComputable: boolean; loaded: number; total: number }) => void) | null } = { onprogress: null };
    onload: (() => void) | null = null;
    onerror: (() => void) | null = null;
    onabort: (() => void) | null = null;
    status = 200;
    responseText = '';
    headers: Record<string, string> = {};
    method = '';
    url = '';
    body: unknown;
    constructor() { FakeXhr.last = this; }
    open(m: string, u: string) { this.method = m; this.url = u; }
    setRequestHeader(k: string, v: string) { this.headers[k] = v; }
    send(b: unknown) { this.body = b; }
  }
  const clip = () => new File(['x'], 'c.mp4', { type: 'video/mp4' });
  const flush = () => new Promise((r) => setTimeout(r, 0));

  beforeEach(() => {
    vi.stubGlobal('XMLHttpRequest', FakeXhr);
    createSignedUploadUrl.mockResolvedValue({ data: { signedUrl: 'https://s/upload/sign/x?token=t', token: 't', path: 'p' }, error: null });
    getSession.mockResolvedValue({ data: { session: { access_token: 'user-jwt' } } });
  });
  afterEach(() => { vi.unstubAllGlobals(); });

  it('reports whole percentages while bytes go up, then resolves with the path', async () => {
    const seen: number[] = [];
    const promise = uploadVideo('u', clip(), { cacheControl: '31536000', onProgress: (p) => seen.push(p) });
    await flush();
    const xhr = FakeXhr.last;
    expect(upload).not.toHaveBeenCalled();
    expect(xhr.method).toBe('PUT');
    expect(xhr.url).toBe('https://s/upload/sign/x?token=t');
    expect(xhr.headers['x-upsert']).toBe('false');
    expect(xhr.headers.Authorization).toBe('Bearer user-jwt');
    expect((xhr.body as FormData).get('cacheControl')).toBe('31536000');
    xhr.upload.onprogress?.({ lengthComputable: true, loaded: 423, total: 1000 });
    xhr.upload.onprogress?.({ lengthComputable: true, loaded: 1000, total: 1000 });
    xhr.onload?.();
    await expect(promise).resolves.toMatch(/^u\/[0-9a-f-]{36}\.mp4$/);
    expect(seen).toEqual([0, 42, 100, 100]);
  });

  it('throws the storage message when the upload is refused', async () => {
    const promise = uploadVideo('u', clip(), { onProgress: () => {} });
    await flush();
    FakeXhr.last.status = 413;
    FakeXhr.last.responseText = JSON.stringify({ message: 'Payload too large' });
    FakeXhr.last.onload?.();
    await expect(promise).rejects.toThrow('Payload too large');
  });

  it('throws when the signed URL cannot be created', async () => {
    createSignedUploadUrl.mockResolvedValue({ data: null, error: { message: 'denied' } });
    await expect(uploadVideo('u', clip(), { onProgress: () => {} })).rejects.toThrow('denied');
  });
});
