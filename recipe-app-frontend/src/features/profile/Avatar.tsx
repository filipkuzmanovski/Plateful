import { useState } from 'react';

const SIZES = {
  sm: 'size-7 text-[13px]',
  md: 'size-9 text-[15px]',
  lg: 'size-16 text-3xl sm:size-20 sm:text-4xl',
} as const;

export const PLACEHOLDER_NAME = 'Plateful cook';

/** A person's photo, or a circle with the first letter of their username ("P" for the placeholder). */
export function Avatar({
  url,
  name,
  size,
  tone = 'tint',
  decorative = false,
}: {
  url: string | null;
  name: string;
  size: 'sm' | 'md' | 'lg';
  tone?: 'tint' | 'ink';
  /** The username is written next to it, so a screen reader should skip the picture (alt=""). */
  decorative?: boolean;
}) {
  const [failed, setFailed] = useState<string | null>(null);
  const box = `${SIZES[size]} shrink-0 rounded-full`;
  // A photo that fails to load falls back to the initial circle (until the url changes).
  if (url && failed !== url) {
    return (
      <img src={url} alt={decorative ? '' : name} onError={() => setFailed(url)} className={`${box} object-cover`} />
    );
  }
  return (
    <span
      {...(decorative ? { 'aria-hidden': true } : { role: 'img', 'aria-label': name })}
      className={`${box} flex items-center justify-center font-serif font-semibold ${
        tone === 'ink' ? 'bg-ink text-on-ink' : 'bg-tint text-ink'
      }`}
    >
      {name.charAt(0).toUpperCase()}
    </span>
  );
}
