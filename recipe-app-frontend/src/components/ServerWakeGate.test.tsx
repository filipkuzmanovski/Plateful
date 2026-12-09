import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '@/test/server';
import ServerWakeGate from './ServerWakeGate';

const HEALTH = 'http://localhost:8080/api/health';
const WAKING_TITLE = 'Waking up the server';
const WAKING_BODY =
  'Plateful runs on a free server that sleeps when nobody is using it. It usually takes about a minute to wake up.';
const DOWN_TITLE = 'The server is not answering';
const DOWN_BODY = 'It may be restarting. Try again in a minute.';

function renderGate() {
  return render(
    <ServerWakeGate>
      <p>app</p>
    </ServerWakeGate>,
  );
}

async function advance(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

describe('ServerWakeGate', () => {
  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('rendersChildrenWhenHealthAnswers', async () => {
    server.use(http.get(HEALTH, () => HttpResponse.json({ status: 'ok' })));
    renderGate();
    expect(await screen.findByText('app')).toBeInTheDocument();
    expect(screen.queryByText(WAKING_TITLE)).toBeNull();
  });

  it('showsNothingBeforeTheDelay', async () => {
    server.use(http.get(HEALTH, () => new Promise<never>(() => {})));
    renderGate();
    await advance(1000);
    expect(screen.queryByText('app')).toBeNull();
    expect(screen.queryByText(WAKING_TITLE)).toBeNull();
  });

  it('showsWakingScreenAfterDelayThenChildren', async () => {
    let calls = 0;
    server.use(
      http.get(HEALTH, () => {
        calls += 1;
        return calls <= 2 ? new HttpResponse(null, { status: 502 }) : HttpResponse.json({ status: 'ok' });
      }),
    );
    renderGate();
    await advance(1500);
    expect(screen.getByText(WAKING_TITLE)).toBeInTheDocument();
    expect(screen.getByText(WAKING_BODY)).toBeInTheDocument();
    expect(screen.queryByText('app')).toBeNull();
    await advance(10000);
    expect(await screen.findByText('app')).toBeInTheDocument();
    expect(screen.queryByText(WAKING_TITLE)).toBeNull();
  });

  it('nonOkStatusIsNotUp', async () => {
    server.use(http.get(HEALTH, () => new HttpResponse(null, { status: 502 })));
    renderGate();
    await advance(10000);
    expect(screen.queryByText('app')).toBeNull();
  });

  it('givesUpAfterThreeMinutesAndRetriesOnClick', async () => {
    server.use(http.get(HEALTH, () => new HttpResponse(null, { status: 502 })));
    renderGate();
    await advance(180000);
    expect(screen.getByText(DOWN_TITLE)).toBeInTheDocument();
    expect(screen.getByText(DOWN_BODY)).toBeInTheDocument();
    const retry = screen.getByRole('button', { name: 'Try again' });

    server.use(http.get(HEALTH, () => HttpResponse.json({ status: 'ok' })));
    await userEvent.setup({ advanceTimers: vi.advanceTimersByTime }).click(retry);
    expect(await screen.findByText('app')).toBeInTheDocument();
  });
});
