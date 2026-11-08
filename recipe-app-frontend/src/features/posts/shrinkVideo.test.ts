import { beforeEach, describe, expect, it, vi } from 'vitest';

const state = vi.hoisted(() => ({
  progress: null as null | ((p: number) => void),
  isValid: true,
  discarded: [] as unknown[],
  canEncode: true,
  throwOnExecute: false,
  outBytes: 100,
  track: { displayWidth: 1920, displayHeight: 1080 } as { displayWidth: number; displayHeight: number } | null,
  initOptions: null as any,
}));

vi.mock('mediabunny', () => {
  class Input {
    getPrimaryVideoTrack = async () => state.track;
    getPrimaryAudioTrack = async () => ({});
    dispose = vi.fn();
  }
  class BufferTarget { buffer: ArrayBuffer | null = null; }
  class Output {
    target = new BufferTarget();
  }
  return {
    ALL_FORMATS: [],
    BlobSource: class {},
    Mp4OutputFormat: class {},
    Quality: class { options: unknown; constructor(options: unknown) { this.options = options; } },
    Input,
    Output,
    BufferTarget,
    canEncodeVideo: async () => state.canEncode,
    canEncodeAudio: async () => state.canEncode,
    Conversion: {
      init: async (options: any) => {
        state.initOptions = options;
        return {
          isValid: state.isValid,
          discardedTracks: state.discarded,
          set onProgress(fn: (p: number) => void) { state.progress = fn; },
          execute: async () => {
            if (state.throwOnExecute) throw new Error('encode failed');
            state.progress?.(0.4);
            options.output.target.buffer = new ArrayBuffer(state.outBytes);
          },
        };
      },
    },
  };
});

import { FALLBACK_MAX_BYTES, shrinkVideo } from './shrinkVideo';

const clip = (bytes: number, type = 'video/quicktime', name = 'a.mov') =>
  new File([new Uint8Array(bytes)], name, { type });

beforeEach(() => {
  state.progress = null;
  state.isValid = true;
  state.discarded = [];
  state.canEncode = true;
  state.throwOnExecute = false;
  state.outBytes = 100;
  state.track = { displayWidth: 1920, displayHeight: 1080 };
  state.initOptions = null;
});

describe('shrinkVideo', () => {
  it('returnsConvertedFile', async () => {
    const out = await shrinkVideo(clip(1000), () => {});
    expect(out).not.toBeNull();
    expect(out!.type).toBe('video/mp4');
    expect(out!.name).toBe('a.mp4');
    expect(out!.size).toBe(100);
  });

  it('asksForAvcAacWithShortSideCapped', async () => {
    await shrinkVideo(clip(1000), () => {});
    expect(state.initOptions.video).toMatchObject({ codec: 'avc', height: 720 });
    expect(state.initOptions.video.width).toBeUndefined();
    expect(state.initOptions.video.quality.options).toEqual({ bitrate: 1_500_000 });
    expect(state.initOptions.audio).toMatchObject({ codec: 'aac' });
    expect(state.initOptions.audio.quality.options).toEqual({ bitrate: 96_000 });
  });

  it('capsWidthForPortraitAndLeavesSmallClipsAlone', async () => {
    state.track = { displayWidth: 1080, displayHeight: 1920 };
    await shrinkVideo(clip(1000), () => {});
    expect(state.initOptions.video).toMatchObject({ width: 720 });
    expect(state.initOptions.video.height).toBeUndefined();

    state.track = { displayWidth: 640, displayHeight: 360 };
    await shrinkVideo(clip(1000), () => {});
    expect(state.initOptions.video.width).toBeUndefined();
    expect(state.initOptions.video.height).toBeUndefined();
  });

  it('reportsProgressAsPercent', async () => {
    const seen: number[] = [];
    await shrinkVideo(clip(1000), (p) => seen.push(p));
    expect(seen).toEqual([40]);
  });

  it('returnsNullWhenATrackWouldBeDiscarded', async () => {
    state.discarded = [{ reason: 'undecodable_source_codec' }];
    expect(await shrinkVideo(clip(1000), () => {})).toBeNull();
  });

  it('returnsNullWhenConversionUnsupported', async () => {
    state.canEncode = false;
    expect(await shrinkVideo(clip(1000), () => {})).toBeNull();
    state.canEncode = true;
    state.isValid = false;
    expect(await shrinkVideo(clip(1000), () => {})).toBeNull();
    state.isValid = true;
    state.throwOnExecute = true;
    expect(await shrinkVideo(clip(1000), () => {})).toBeNull();
  });

  it('keepsOriginalMp4WhenSmaller', async () => {
    const original = clip(50, 'video/mp4', 'b.mp4');
    expect(await shrinkVideo(original, () => {})).toBe(original);
  });

  it('usesShrunkFileWhenOriginalMp4IsBigger', async () => {
    const original = clip(500, 'video/mp4', 'b.mp4');
    const out = await shrinkVideo(original, () => {});
    expect(out).not.toBe(original);
    expect(out!.size).toBe(100);
  });

  it('usesShrunkFileForNonMp4EvenWhenBigger', async () => {
    state.outBytes = 200;
    const out = await shrinkVideo(clip(50), () => {});
    expect(out!.type).toBe('video/mp4');
    expect(out!.size).toBe(200);
  });

  it('exportsTheFallbackCap', () => {
    expect(FALLBACK_MAX_BYTES).toBe(20_971_520);
  });
});
