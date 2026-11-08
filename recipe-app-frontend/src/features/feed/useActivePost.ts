import { useEffect, useState, type RefObject } from 'react';

/** Marks one feed item in the DOM; `useActivePost` reads the index from it. */
export const FEED_INDEX_ATTR = 'data-feed-index';

/**
 * The index of the feed item at least 60% visible in `container`. Starts at 0 and stays there where
 * IntersectionObserver is missing. `itemCount` re-runs the observation when items are added.
 */
export function useActivePost(container: RefObject<HTMLElement | null>, itemCount: number): number {
  const [active, setActive] = useState(0);
  useEffect(() => {
    const root = container.current;
    if (!root || typeof IntersectionObserver === 'undefined') return;
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting && entry.intersectionRatio >= 0.6) {
            setActive(Number((entry.target as HTMLElement).getAttribute(FEED_INDEX_ATTR)));
          }
        }
      },
      { root, threshold: [0.6] },
    );
    root.querySelectorAll(`[${FEED_INDEX_ATTR}]`).forEach((el) => observer.observe(el));
    return () => observer.disconnect();
  }, [container, itemCount]);
  return active;
}
