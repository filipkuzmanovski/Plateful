const CAPTION_MAX = 300;

/** The post caption with a live character counter. */
export function CaptionField({ value, onChange }: { value: string; onChange: (caption: string) => void }) {
  return (
    <label className="block">
      <span className="mb-1.5 block text-[15px] font-semibold text-ink">
        Caption <span className="font-normal text-ink-soft">(optional)</span>
      </span>
      <textarea
        rows={3}
        maxLength={CAPTION_MAX}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        className="w-full rounded-lg border border-field bg-surface px-3.5 py-2.5 text-base leading-relaxed text-ink transition placeholder:text-ink-soft hover:border-ink-soft focus:border-ink focus:ring-4 focus:ring-ink/15 focus:outline-none sm:text-[15px]"
      />
      <span className="mt-1 block text-right text-[13px] text-ink-soft tabular-nums" aria-live="polite">
        {value.length}/{CAPTION_MAX}
      </span>
    </label>
  );
}
