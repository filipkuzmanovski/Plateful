import { useEffect, useRef, useState, type KeyboardEvent, type PointerEvent } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { ApiError } from '@/api/client';
import { deleteAvatarFiles, uploadAvatar } from '@/api/avatars';
import { removeAvatar, setAvatar } from '@/api/users';
import { useAuth } from '@/auth/AuthProvider';
import { Button } from '@/components/ui';
import { Avatar, PLACEHOLDER_NAME } from './Avatar';
import { cropAvatar, readImage } from './cropAvatar';

export const STORAGE_FULL_MESSAGE = 'Photo uploads are paused while we free up space.';
const BOX = 280; // longer side of the crop preview, in CSS pixels
const STEP = 10;

interface Picked { file: File; url: string; w: number; h: number; scale: number }

const clamp = (n: number, max: number) => Math.min(Math.max(n, 0), max);

/** Photo block of the settings: Change (pick, move the square, Save) and Remove. */
export function AvatarPicker() {
  const { profile, setProfile } = useAuth();
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const drag = useRef<{ px: number; py: number; x: number; y: number } | null>(null);
  const [picked, setPicked] = useState<Picked | null>(null);
  const [pos, setPos] = useState({ x: 0, y: 0 });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => () => { if (picked) URL.revokeObjectURL(picked.url); }, [picked]);

  if (!profile) return null;

  // Displayed size of the image and of the square (the shorter side), both in CSS pixels.
  const view = picked && { w: picked.w * picked.scale, h: picked.h * picked.scale };
  const square = view ? Math.min(view.w, view.h) : 0;

  async function onPick(file: File | undefined) {
    if (!file) return;
    setError(null);
    if (!file.type.startsWith('image/')) {
      setError('Please choose an image file.');
      return;
    }
    try {
      const bitmap = await readImage(file);
      const scale = BOX / Math.max(bitmap.width, bitmap.height);
      const w = bitmap.width * scale;
      const h = bitmap.height * scale;
      const side = Math.min(w, h);
      setPos({ x: (w - side) / 2, y: (h - side) / 2 });
      setPicked({ file, url: URL.createObjectURL(file), w: bitmap.width, h: bitmap.height, scale });
      bitmap.close?.();
    } catch {
      setError("We couldn't read that file. Try a different image.");
    }
  }

  const move = (x: number, y: number) =>
    view && setPos({ x: clamp(x, view.w - square), y: clamp(y, view.h - square) });

  const onPointerDown = (e: PointerEvent<HTMLDivElement>) => {
    drag.current = { px: e.clientX, py: e.clientY, x: pos.x, y: pos.y };
    e.currentTarget.setPointerCapture?.(e.pointerId);
  };
  const onPointerMove = (e: PointerEvent<HTMLDivElement>) => {
    const d = drag.current;
    if (d) move(d.x + e.clientX - d.px, d.y + e.clientY - d.py);
  };
  const onPointerUp = () => { drag.current = null; };
  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    const dx = e.key === 'ArrowLeft' ? -STEP : e.key === 'ArrowRight' ? STEP : 0;
    const dy = e.key === 'ArrowUp' ? -STEP : e.key === 'ArrowDown' ? STEP : 0;
    if (!dx && !dy) return;
    e.preventDefault();
    move(pos.x + dx, pos.y + dy);
  };

  function refreshed(updated: Parameters<typeof setProfile>[0]) {
    setProfile(updated);
    void queryClient.invalidateQueries({ queryKey: ['user', updated.id] });
  }

  async function onSave() {
    if (!picked || !profile) return;
    setBusy(true);
    setError(null);
    let path: string | null = null;
    try {
      const k = 1 / picked.scale;
      const blob = await cropAvatar(picked.file, { x: pos.x * k, y: pos.y * k, size: square * k });
      path = await uploadAvatar(profile.id, blob);
      refreshed(await setAvatar(path));
      setPicked(null);
      toast.success('Photo updated');
    } catch (err) {
      if (path) void deleteAvatarFiles([path]); // the save was refused: do not leave the file behind
      if (err instanceof ApiError && err.status === 507) setError(STORAGE_FULL_MESSAGE);
      else setError(err instanceof ApiError ? err.detail : 'Something went wrong');
    } finally {
      setBusy(false);
    }
  }

  async function onRemove() {
    setBusy(true);
    setError(null);
    try {
      refreshed(await removeAvatar());
      toast.success('Photo removed');
    } catch (err) {
      setError(err instanceof ApiError ? err.detail : 'Something went wrong');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div>
      <div className="flex flex-wrap items-center gap-4">
        <Avatar url={profile.avatarUrl} name={profile.username ?? PLACEHOLDER_NAME} size="lg" tone="ink" />
        <input
          ref={input}
          type="file"
          accept="image/*"
          className="sr-only"
          tabIndex={-1}
          aria-label="Choose a photo"
          onChange={(e) => { void onPick(e.target.files?.[0]); e.target.value = ''; }}
        />
        <Button type="button" variant="outline" disabled={busy} onClick={() => input.current?.click()}>
          Change photo
        </Button>
        {profile.avatarUrl && (
          <Button type="button" variant="outline" disabled={busy} onClick={() => void onRemove()}>
            Remove photo
          </Button>
        )}
      </div>

      {picked && view && (
        <div className="mt-4">
          <div className="relative overflow-hidden rounded-lg bg-tint" style={{ width: view.w, height: view.h }}>
            <img src={picked.url} alt="" draggable={false} className="block size-full select-none" />
            <div
              role="group"
              tabIndex={0}
              aria-label="Crop area. Drag it, or use the arrow keys, to choose the part of the photo to keep."
              onPointerDown={onPointerDown}
              onPointerMove={onPointerMove}
              onPointerUp={onPointerUp}
              onPointerCancel={onPointerUp}
              onKeyDown={onKeyDown}
              style={{ width: square, height: square, left: pos.x, top: pos.y, touchAction: 'none' }}
              className="absolute cursor-move rounded-full border-2 border-on-ink shadow-[0_0_0_9999px_rgba(0,0,0,0.5)] focus:outline-none focus-visible:ring-4 focus-visible:ring-ink/40"
            />
          </div>
          <div className="mt-3 flex gap-2">
            <Button type="button" disabled={busy} onClick={() => void onSave()}>Save photo</Button>
            <Button type="button" variant="ghost" disabled={busy} onClick={() => setPicked(null)}>Cancel</Button>
          </div>
        </div>
      )}
      {error && <p role="alert" className="mt-3 text-[13px] font-medium text-danger">{error}</p>}
    </div>
  );
}
