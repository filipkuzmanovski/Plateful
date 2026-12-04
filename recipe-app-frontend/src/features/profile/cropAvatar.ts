export const AVATAR_SIZE = 256;

export interface Crop { x: number; y: number; size: number }

/** Decodes the picked file; rejects when the browser cannot read it as an image. */
export async function readImage(file: Blob): Promise<ImageBitmap> {
  return createImageBitmap(file);
}

function toBlob(canvas: HTMLCanvasElement, type: string, quality: number): Promise<Blob | null> {
  return new Promise((resolve) => canvas.toBlob(resolve, type, quality));
}

/** Draws the square `crop` (in source pixels) at 256 x 256; WebP at 0.8, or JPEG at 0.85 where WebP is unsupported. */
export async function cropAvatar(file: Blob, crop: Crop): Promise<Blob> {
  const bitmap = await readImage(file);
  const canvas = document.createElement('canvas');
  canvas.width = AVATAR_SIZE;
  canvas.height = AVATAR_SIZE;
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('Canvas is not available');
  ctx.drawImage(bitmap, crop.x, crop.y, crop.size, crop.size, 0, 0, AVATAR_SIZE, AVATAR_SIZE);
  bitmap.close?.();
  const webp = await toBlob(canvas, 'image/webp', 0.8);
  if (webp && webp.type === 'image/webp') return webp;
  const jpeg = await toBlob(canvas, 'image/jpeg', 0.85);
  if (!jpeg) throw new Error('Could not prepare the photo');
  return jpeg;
}
