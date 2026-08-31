import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../api/client', () => ({
  ingestBusinessEvent: vi.fn(),
  fetchBusinessEventCount: vi.fn(),
}));

import { ingestBusinessEvent } from '../api/client';
import {
  getBusinessEventDiagnostics,
  resetBusinessEventDiagnosticsForTest,
  track,
} from './businessEvents';

describe('businessEvents SDK', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    resetBusinessEventDiagnosticsForTest();
  });

  it('generates one event id and reuses it for the bounded retry', async () => {
    ingestBusinessEvent
      .mockRejectedValueOnce(new Error('temporary'))
      .mockResolvedValueOnce({ code: 0 });

    await track('mbank_card_click', { card_type: 'wealth' });

    expect(ingestBusinessEvent).toHaveBeenCalledTimes(2);
    const first = ingestBusinessEvent.mock.calls[0][0];
    const retry = ingestBusinessEvent.mock.calls[1][0];
    expect(first.event_id).toBeTruthy();
    expect(retry.event_id).toBe(first.event_id);
    expect(getBusinessEventDiagnostics()).toMatchObject({
      attempted: 1,
      delivered: 1,
      failed: 0,
      retries: 1,
      lastStatus: 'delivered',
    });
  });

  it('contains final delivery loss in a visible safe diagnostic state', async () => {
    ingestBusinessEvent.mockRejectedValue(new Error('secret transport detail'));
    vi.spyOn(console, 'warn').mockImplementation(() => {});

    await expect(track('mbank_page_view', { page: 'chat' })).resolves.toBeUndefined();

    expect(getBusinessEventDiagnostics()).toMatchObject({
      attempted: 1,
      delivered: 0,
      failed: 1,
      retries: 1,
      lastStatus: 'failed',
    });
    expect(console.warn).toHaveBeenCalledWith('[businessEvents] delivery failed');
  });
});
