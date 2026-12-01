import { useEffect, useId, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { X } from 'lucide-react';
import { browseRecipes } from '@/api/recipes';
import { Button, TextInput } from '@/components/ui';

export interface LinkedRecipe { id: string; title: string }

const MIN_QUERY = 2;
const RESULTS = 5;
const DEBOUNCE_MS = 250;

/** Optional link from a post to a live recipe, found with the same search the browse page uses. */
export function RecipeLinkPicker({
  value,
  onChange,
}: {
  value: LinkedRecipe | null;
  onChange: (recipe: LinkedRecipe | null) => void;
}) {
  const labelId = useId();
  const [text, setText] = useState('');
  const [query, setQuery] = useState('');
  useEffect(() => {
    const timer = setTimeout(() => setQuery(text.trim()), DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [text]);

  const search = useQuery({
    queryKey: ['recipes', 'postLink', query],
    queryFn: () => browseRecipes({}, 0, RESULTS, 'newest', query),
    enabled: !value && query.length >= MIN_QUERY,
  });
  const results = search.data?.content ?? [];

  return (
    <section aria-labelledby={labelId}>
      <span id={labelId} className="mb-1.5 block text-[15px] font-semibold text-ink">
        Linked recipe <span className="font-normal text-ink-soft">(optional)</span>
      </span>
      {value ? (
        <div className="flex items-center justify-between gap-2 rounded-lg border border-rule bg-surface px-3.5 py-2">
          <span className="min-w-0 truncate text-[15px] text-ink">{value.title}</span>
          <Button
            type="button"
            variant="ghost"
            aria-label="Remove linked recipe"
            className="!size-10 !min-h-10 shrink-0 !p-0"
            onClick={() => onChange(null)}
          >
            <X aria-hidden="true" className="size-4" />
          </Button>
        </div>
      ) : (
        <>
          <TextInput
            type="search"
            aria-labelledby={labelId}
            placeholder="Search recipes"
            value={text}
            onChange={(e) => setText(e.target.value)}
          />
          {results.length > 0 && (
            <ul className="mt-2 divide-y divide-rule overflow-hidden rounded-lg border border-rule bg-surface">
              {results.map((r) => (
                <li key={r.id}>
                  <button
                    type="button"
                    onClick={() => {
                      onChange({ id: r.id, title: r.title });
                      setText('');
                    }}
                    className="flex min-h-11 w-full items-center px-3.5 py-2 text-left text-[15px] text-ink transition-colors hover:bg-tint"
                  >
                    {r.title}
                  </button>
                </li>
              ))}
            </ul>
          )}
          {search.isSuccess && results.length === 0 && (
            <p className="mt-2 text-[13px] text-ink-soft">No recipes found.</p>
          )}
        </>
      )}
    </section>
  );
}
