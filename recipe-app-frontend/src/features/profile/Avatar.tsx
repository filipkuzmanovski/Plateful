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
}: {
  url: string | null;
  name: string;
  size: 'sm' | 'md' | 'lg';
  tone?: 'tint' | 'ink';
}) {
  const box = `${SIZES[size]} shrink-0 rounded-full`;
  if (url) return <img src={url} alt={name} className={`${box} object-cover`} />;
  return (
    <span
      className={`${box} flex items-center justify-center font-serif font-semibold ${
        tone === 'ink' ? 'bg-ink text-on-ink' : 'bg-tint text-ink'
      }`}
    >
      {name.charAt(0).toUpperCase()}
    </span>
  );
}
