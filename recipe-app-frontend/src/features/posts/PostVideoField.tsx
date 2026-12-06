import { useEffect, useId, useRef, useState } from 'react';
import { LoaderCircle, RefreshCw, Trash2, Video } from 'lucide-react';
import {
  ACCEPTED_VIDEO_TYPES,
  MAX_VIDEO_BYTES,
  MAX_VIDEO_SECONDS,
  deleteVideoFiles,
  publicVideoUrl,
  uploadPoster,
  uploadVideo,
} from '@/api/videos';
import { capturePoster, probeVideo } from '@/lib/videoProbe';
import { formatClock } from '@/lib/formatClock';
import { Button } from '@/components/ui';
import {
  POSTER_AT_SECONDS,
  TOO_LONG_MESSAGE,
  TYPE_MESSAGE,
  UNPLAYABLE_MESSAGE,
  UPLOAD_FAILED_MESSAGE,
} from '@/features/authoring/VideoPicker';
import { FALLBACK_MAX_BYTES, shrinkVideo } from './shrinkVideo';
import type { RecipeVideoInput } from '@/lib/types';

const CANT_SHRINK_MESSAGE = "Your browser can't shrink this video. Try a shorter clip or another browser.";
/** Posted files never change (every upload gets a new name), so they may be cached for a year. */
const POST_CACHE_CONTROL = '31536000';

type Phase = { kind: 'preparing'; pct: number } | { kind: 'uploading'; pct: number } | null;

/**
 * The video step of a post: checks the clip, shrinks it in the browser, then uploads it and its poster.
 * `value` reaches `onChange` only once both files are uploaded. A clip this field replaces or removes is
 * deleted from storage here, because nothing else refers to it yet.
 */
export function PostVideoField({
  value,
  onChange,
  onBusyChange,
  userId,
  disabled,
}: {
  value: RecipeVideoInput | null;
  onChange: (video: RecipeVideoInput | null) => void;
  onBusyChange: (busy: boolean) => void;
  userId: string;
  disabled: boolean;
}) {
  const labelId = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const [phase, setPhase] = useState<Phase>(null);
  const [message, setMessage] = useState<string | null>(null);
  const busy = phase !== null;

  const mounted = useRef(true);
  const onChangeRef = useRef(onChange);
  const onBusyChangeRef = useRef(onBusyChange);
  useEffect(() => {
    onChangeRef.current = onChange;
    onBusyChangeRef.current = onBusyChange;
  });
  useEffect(() => {
    onBusyChangeRef.current(busy);
  }, [busy]);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  async function onFile(file: File) {
    setMessage(null);
    if (!ACCEPTED_VIDEO_TYPES.includes(file.type) || file.size > MAX_VIDEO_BYTES) {
      setMessage(TYPE_MESSAGE);
      return;
    }
    setPhase({ kind: 'preparing', pct: 0 });
    try {
      const probe = await probeVideo(file);
      if (!probe.playable) {
        setMessage(UNPLAYABLE_MESSAGE);
        return;
      }
      const durationSeconds = Math.ceil(probe.durationSeconds);
      if (durationSeconds > MAX_VIDEO_SECONDS) {
        setMessage(TOO_LONG_MESSAGE);
        return;
      }

      const shrunk = await shrinkVideo(file, (pct) => {
        if (mounted.current) setPhase({ kind: 'preparing', pct });
      });
      // The browser could not shrink it: a small clip goes up as it is, a bigger one is refused.
      if (!shrunk && file.size > FALLBACK_MAX_BYTES) {
        setMessage(CANT_SHRINK_MESSAGE);
        return;
      }
      const upload = shrunk ?? file;

      let posterBlob: Blob;
      try {
        posterBlob = await capturePoster(file, POSTER_AT_SECONDS);
      } catch {
        setMessage(UNPLAYABLE_MESSAGE);
        return;
      }

      if (mounted.current) setPhase({ kind: 'uploading', pct: 0 });
      const options = { cacheControl: POST_CACHE_CONTROL };
      const [clip, poster] = await Promise.allSettled([
        uploadVideo(userId, upload, {
          ...options,
          onProgress: (pct) => {
            if (mounted.current) setPhase({ kind: 'uploading', pct });
          },
        }),
        uploadPoster(userId, posterBlob, options),
      ]);
      if (clip.status === 'rejected' || poster.status === 'rejected') {
        // Never leave one half of the pair behind.
        void deleteVideoFiles([clip, poster].flatMap((r) => (r.status === 'fulfilled' ? [r.value] : [])));
        setMessage(UPLOAD_FAILED_MESSAGE);
        return;
      }
      if (!mounted.current) {
        void deleteVideoFiles([clip.value, poster.value]);
        return;
      }
      if (value) void deleteVideoFiles([value.path, value.posterPath]);
      onChangeRef.current({ path: clip.value, posterPath: poster.value, durationSeconds });
    } catch {
      if (mounted.current) setMessage(UPLOAD_FAILED_MESSAGE);
    } finally {
      if (mounted.current) setPhase(null);
    }
  }

  function remove() {
    if (value) void deleteVideoFiles([value.path, value.posterPath]);
    setMessage(null);
    onChangeRef.current(null);
  }

  const locked = disabled || busy;

  return (
    <section aria-labelledby={labelId}>
      <span id={labelId} className="mb-2 block text-[15px] font-semibold text-ink">
        Video
      </span>

      {value ? (
        <div className="mb-3 flex flex-wrap items-center gap-3">
          <div className="relative h-28 w-16 shrink-0 overflow-hidden rounded-md bg-tint">
            <img src={publicVideoUrl(value.posterPath)} alt="Video poster" className="size-full object-cover" />
            <span className="absolute right-1 bottom-1 rounded-sm bg-ink/85 px-1 py-0.5 text-[12px] font-semibold text-on-ink tabular-nums">
              {formatClock(value.durationSeconds)}
            </span>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button type="button" variant="outline" disabled={locked} onClick={() => inputRef.current?.click()}>
              <RefreshCw aria-hidden="true" className="size-4" />
              Replace
            </Button>
            <Button type="button" variant="ghost" disabled={locked} onClick={remove}>
              <Trash2 aria-hidden="true" className="size-4" />
              Remove
            </Button>
          </div>
        </div>
      ) : (
        <Button type="button" variant="outline" disabled={locked} onClick={() => inputRef.current?.click()}>
          <Video aria-hidden="true" className="size-4" />
          Add video
        </Button>
      )}
      <input
        ref={inputRef}
        type="file"
        hidden
        disabled={locked}
        aria-label="Add video"
        accept={ACCEPTED_VIDEO_TYPES.join(',')}
        onChange={(e) => {
          const file = e.target.files?.[0];
          e.target.value = ''; // so choosing the same file again still fires change
          if (file) void onFile(file);
        }}
      />

      {phase && (
        <p role="status" className="mt-2 flex items-center gap-2 text-[15px] text-ink-soft">
          <LoaderCircle aria-hidden="true" className="size-4 animate-spin text-ink-soft" />
          {phase.kind === 'preparing' ? `Preparing video… ${phase.pct}%` : `Uploading video… ${phase.pct}%`}
        </p>
      )}
      <p className="mt-2 text-[13px] text-ink-soft">MP4, WebM or MOV, up to {MAX_VIDEO_SECONDS} seconds and 50 MB.</p>
      {message && (
        <p role="alert" className="mt-1.5 text-[13px] font-medium text-danger">
          {message}
        </p>
      )}
    </section>
  );
}
