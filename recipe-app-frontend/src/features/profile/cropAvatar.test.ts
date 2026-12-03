import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cropAvatar } from './cropAvatar';

const drawImage = vi.fn();
let supportsWebp = true;
let canvas: { width: number; height: number };

beforeEach(() => {
  drawImage.mockReset();
  supportsWebp = true;
  vi.stubGlobal('createImageBitmap', vi.fn(async () => ({ width: 800, height: 600, close() {} })));
  const real = document.createElement.bind(document);
  vi.spyOn(document, 'createElement').mockImplementation((tag: string, o?: ElementCreationOptions) => {
    if (tag !== 'canvas') return real(tag, o);
    canvas = {
      width: 0,
      height: 0,
      getContext: () => ({ drawImage }),
      toBlob: (cb: BlobCallback, type: string) =>
        cb(new Blob(['x'], { type: type === 'image/webp' && !supportsWebp ? 'image/png' : type })),
    } as never;
    return canvas as never;
  });
});
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

describe('cropAvatar', () => {
  it('draws the square at 256 x 256 and returns webp', async () => {
    const blob = await cropAvatar(new Blob(['i']), { x: 100, y: 0, size: 600 });
    expect(canvas.width).toBe(256);
    expect(canvas.height).toBe(256);
    expect(drawImage).toHaveBeenCalledWith(expect.anything(), 100, 0, 600, 600, 0, 0, 256, 256);
    expect(blob.type).toBe('image/webp');
  });

  it('falls back to jpeg when webp is not supported', async () => {
    supportsWebp = false;
    const blob = await cropAvatar(new Blob(['i']), { x: 0, y: 0, size: 600 });
    expect(blob.type).toBe('image/jpeg');
  });
});
