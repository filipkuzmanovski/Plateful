import { useEffect, useState, type ReactNode } from 'react';
import { Server, ServerOff } from 'lucide-react';
import { API_BASE_URL } from '@/api/client';
import { Button, Spinner } from '@/components/ui';

type GateState = 'checking' | 'waking' | 'down' | 'up';

const SHOW_AFTER_MS = 1500;
const RETRY_EVERY_MS = 3000;
const PROBE_TIMEOUT_MS = 10000;
const GIVE_UP_AFTER_MS = 180000;

// Free hosting puts the backend to sleep. Hold the app until /api/health
// answers, and explain the wait if it takes more than a moment.
export default function ServerWakeGate({ children }: { children: ReactNode }) {
  const [state, setState] = useState<GateState>('checking');
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    const timers = new Set<ReturnType<typeof setTimeout>>();
    const controllers = new Set<AbortController>();
    const later = (fn: () => void, ms: number) => {
      const id = setTimeout(() => {
        timers.delete(id);
        fn();
      }, ms);
      timers.add(id);
    };
    const sleep = (ms: number) => new Promise<void>((resolve) => later(resolve, ms));

    const probe = async () => {
      const controller = new AbortController();
      controllers.add(controller);
      const abortId = setTimeout(() => controller.abort(), PROBE_TIMEOUT_MS);
      try {
        const res = await fetch(`${API_BASE_URL}/api/health`, { signal: controller.signal });
        return res.ok;
      } catch {
        return false;
      } finally {
        clearTimeout(abortId);
        controllers.delete(controller);
      }
    };

    const run = async () => {
      const cycleStart = Date.now();
      later(() => setState((s) => (s === 'checking' ? 'waking' : s)), SHOW_AFTER_MS);
      while (!cancelled) {
        const probeStart = Date.now();
        if (await probe()) {
          if (!cancelled) setState('up');
          return;
        }
        if (cancelled) return;
        if (Date.now() - cycleStart >= GIVE_UP_AFTER_MS) break;
        await sleep(Math.max(0, RETRY_EVERY_MS - (Date.now() - probeStart)));
        if (Date.now() - cycleStart >= GIVE_UP_AFTER_MS) break;
      }
      if (!cancelled) setState('down');
    };

    void run();
    return () => {
      cancelled = true;
      timers.forEach(clearTimeout);
      controllers.forEach((c) => c.abort());
    };
  }, [attempt]);

  if (state === 'up') return <>{children}</>;
  if (state === 'checking') return null;

  const waking = state === 'waking';
  const Icon = waking ? Server : ServerOff;
  return (
    <div
      role="status"
      aria-live="polite"
      className="flex min-h-screen flex-col items-center justify-center gap-3 px-4 text-center"
    >
      <Icon aria-hidden="true" className="size-6 text-ink-soft" strokeWidth={1.5} />
      <p className="max-w-sm font-serif text-[22px] leading-snug text-ink">
        {waking ? 'Waking up the server' : 'The server is not answering'}
      </p>
      <p className="max-w-sm text-[15px] text-ink-soft">
        {waking
          ? 'Plateful runs on a free server that sleeps when nobody is using it. It usually takes about a minute to wake up.'
          : 'It may be restarting. Try again in a minute.'}
      </p>
      {waking ? (
        <Spinner />
      ) : (
        <Button
          onClick={() => {
            setState('checking');
            setAttempt((n) => n + 1);
          }}
        >
          Try again
        </Button>
      )}
    </div>
  );
}
