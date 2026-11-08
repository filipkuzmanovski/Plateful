import { useRef, type KeyboardEvent, type ReactNode } from 'react';
import { useSearchParams } from 'react-router';

const TABS = [
  { key: 'mine', label: 'My recipes' },
  { key: 'posts', label: 'Posts' },
  { key: 'saved', label: 'Saved' },
  { key: 'cookbooks', label: 'Cookbooks' },
  { key: 'ai', label: 'AI recipes' },
  { key: 'preferences', label: 'Preferences' },
] as const;

type TabKey = (typeof TABS)[number]['key'];

const tabId = (key: TabKey) => `profile-tab-${key}`;
const panelId = (key: TabKey) => `profile-panel-${key}`;

/**
 * The "My recipes" / "Saved" / "Cookbooks" / "AI recipes" / "Preferences" tabs on the user's own profile. The selected tab lives in the URL
 * (`?tab=posts`, `?tab=saved`, `?tab=cookbooks`, `?tab=ai` or `?tab=preferences`; anything else is "My recipes"). Arrow keys move focus and select (automatic activation).
 * Only the selected panel's content is rendered, so the Saved, Cookbooks and AI recipes lists and preferences are not fetched until opened.
 */
export function ProfileTabs({
  mine,
  posts,
  saved,
  cookbooks,
  ai,
  preferences,
  needsAttention = 0,
}: {
  mine: ReactNode;
  posts: ReactNode;
  saved: ReactNode;
  cookbooks: ReactNode;
  ai: ReactNode;
  preferences: ReactNode;
  /** Rejected recipes the author should look at; shown in the "My recipes" label when above 0. */
  needsAttention?: number;
}) {
  const [params, setParams] = useSearchParams();
  const tabParam = params.get('tab');
  const selected: TabKey = TABS.find((t) => t.key === tabParam)?.key ?? 'mine';
  const tabRefs = useRef<Record<TabKey, HTMLButtonElement | null>>({ mine: null, posts: null, saved: null, cookbooks: null, ai: null, preferences: null });

  function select(key: TabKey) {
    const next = new URLSearchParams(params);
    if (key === 'mine') next.delete('tab');
    else next.set('tab', key);
    setParams(next, { replace: true });
  }

  function onKeyDown(e: KeyboardEvent) {
    if (e.altKey || e.ctrlKey || e.metaKey || e.shiftKey) return; // leave Alt+Arrow (browser back/forward) etc. alone
    const current = TABS.findIndex((t) => t.key === selected);
    let target: number;
    switch (e.key) {
      case 'ArrowRight': target = (current + 1) % TABS.length; break;
      case 'ArrowLeft': target = (current - 1 + TABS.length) % TABS.length; break;
      case 'Home': target = 0; break;
      case 'End': target = TABS.length - 1; break;
      default: return;
    }
    e.preventDefault();
    const key = TABS[target].key;
    select(key);
    tabRefs.current[key]?.focus();
  }

  const content: Record<TabKey, ReactNode> = { mine, posts, saved, cookbooks, ai, preferences };

  return (
    <div className="mt-10">
      <div
        role="tablist"
        aria-label="Your recipes and preferences"
        onKeyDown={onKeyDown}
        className="mb-6 flex border-b border-rule max-sm:overflow-x-auto"
      >
        {TABS.map(({ key, label }) => {
          const active = key === selected;
          return (
            <button
              key={key}
              ref={(el) => { tabRefs.current[key] = el; }}
              type="button"
              role="tab"
              id={tabId(key)}
              aria-selected={active}
              aria-controls={panelId(key)}
              tabIndex={active ? 0 : -1}
              onClick={() => select(key)}
              className={`min-h-11 shrink-0 border-b-2 px-4 sm:-mb-px text-[15px] font-semibold transition-colors duration-200 focus-visible:-outline-offset-2 ${
                active ? 'border-ink text-ink' : 'border-transparent text-ink-soft hover:text-ink'
              }`}
            >
              {key === 'mine' && needsAttention > 0 ? `${label} · ${needsAttention} needs attention` : label}
            </button>
          );
        })}
      </div>
      {TABS.map(({ key }) => (
        <div key={key} role="tabpanel" id={panelId(key)} aria-labelledby={tabId(key)} tabIndex={0} hidden={key !== selected}>
          {key === selected && content[key]}
        </div>
      ))}
    </div>
  );
}
