// The only Mediabunny code in the app; tests replace this module's dependency.
import {
  ALL_FORMATS,
  BlobSource,
  BufferTarget,
  Conversion,
  Input,
  Mp4OutputFormat,
  Output,
  Quality,
  canEncodeAudio,
  canEncodeVideo,
} from 'mediabunny';

/** Without shrinking, a clip may be uploaded unchanged only up to this size. */
export const FALLBACK_MAX_BYTES = 20_971_520;

const MAX_SHORT_SIDE = 720;
const VIDEO_BITRATE = 1_500_000;
const AUDIO_BITRATE = 96_000;
const MP4 = 'video/mp4';

/** Width/height to ask for: only the short side is capped, the other follows the aspect ratio. Empty when no downscale is needed. */
function targetSize(width: number, height: number): { width?: number; height?: number } {
  if (Math.min(width, height) <= MAX_SHORT_SIDE) return {};
  return width <= height ? { width: MAX_SHORT_SIDE } : { height: MAX_SHORT_SIDE };
}

function mp4Name(name: string): string {
  return `${name.replace(/\.[^./\\]+$/, '') || 'video'}.mp4`;
}

/**
 * Re-encodes the clip to MP4 (H.264 + AAC), short side at most 720 px, about 1.5 Mbit/s video and 96 kbit/s audio.
 * `onProgress` gets whole percents. Returns the shrunk file, the original when it already is an MP4 that is no
 * bigger than the result, or null when this browser cannot shrink the clip.
 */
export async function shrinkVideo(file: File, onProgress: (pct: number) => void): Promise<File | null> {
  const input = new Input({ source: new BlobSource(file), formats: ALL_FORMATS });
  try {
    const track = await input.getPrimaryVideoTrack();
    if (!track) return null;
    const size = targetSize(track.displayWidth, track.displayHeight);
    const video = { ...size, codec: 'avc' as const, quality: new Quality({ bitrate: VIDEO_BITRATE }) };
    const audio = { codec: 'aac' as const, quality: new Quality({ bitrate: AUDIO_BITRATE }) };

    const outW = size.width ?? Math.round((track.displayWidth * (size.height ?? track.displayHeight)) / track.displayHeight);
    const outH = size.height ?? Math.round((track.displayHeight * (size.width ?? track.displayWidth)) / track.displayWidth);
    if (!(await canEncodeVideo('avc', { width: outW, height: outH, quality: video.quality }))) return null;
    if ((await input.getPrimaryAudioTrack()) && !(await canEncodeAudio('aac', { quality: audio.quality }))) return null;

    const output = new Output({ format: new Mp4OutputFormat(), target: new BufferTarget() });
    const conversion = await Conversion.init({ input, output, video, audio, copy: false, showWarnings: false });
    // A conversion that drops a track would silently lose audio or video: treat it as unsupported.
    if (!conversion.isValid || conversion.discardedTracks.length > 0) return null;
    conversion.onProgress = (p) => onProgress(Math.min(100, Math.max(0, Math.round(p * 100))));
    await conversion.execute();

    const buffer = output.target.buffer;
    if (!buffer) return null;
    const shrunk = new File([buffer], mp4Name(file.name), { type: MP4 });
    return file.type === MP4 && file.size <= shrunk.size ? file : shrunk;
  } catch {
    return null; // no WebCodecs, an unreadable clip or a failed encode: the caller applies the fallback rule
  } finally {
    input.dispose();
  }
}
