import React from 'react';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import GraphRunView from '../GraphRunView';

const tvd = {
  traceId: 'scoped-trace', runCanvas: 'collected', spans: [], roots: [],
  collectedSpans: [{ spanId: 'one', operationName: 'fixture span', spanKind: 'AGENT' }],
};
let image;
let linkClick;
let revoke;
let originalUrls;
let toDataURL;

beforeEach(() => {
  originalUrls = { create: URL.createObjectURL, revoke: URL.revokeObjectURL };
  URL.createObjectURL = vi.fn(() => 'blob:fixture');
  URL.revokeObjectURL = revoke = vi.fn();
  vi.stubGlobal('Image', class { constructor() { image = this; } });
  linkClick = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
  toDataURL = vi.spyOn(HTMLCanvasElement.prototype, 'toDataURL').mockReturnValue('data:image/fixture');
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue({
    fillRect: vi.fn(), drawImage: vi.fn(),
  });
});

afterEach(() => {
  URL.createObjectURL = originalUrls.create;
  URL.revokeObjectURL = originalUrls.revoke;
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  image = null;
});

function start(access, format = 'png') {
  const view = render(<GraphRunView tvd={tvd} onSelect={vi.fn()} graphExportAccess={access} />);
  fireEvent.click(screen.getByTestId('tvd-gsave'));
  fireEvent.click(view.container.querySelector(`[data-save-fmt="${format}"]`));
  return view;
}

test.each([['png', 'png'], ['jpeg', 'jpg']])('authorized %s verifies before handing off the file', async (format, ext) => {
  let permit;
  const access = { isCurrent: () => true, revalidate: vi.fn(() => new Promise((resolve) => { permit = resolve; })) };
  start(access, format);
  act(() => { void image.onload(); });
  expect(linkClick).not.toHaveBeenCalled();
  expect(access.revalidate).toHaveBeenCalledWith(expect.any(AbortSignal));
  await act(async () => permit(true));
  expect(toDataURL).toHaveBeenCalledWith(`image/${format}`);
  expect(linkClick).toHaveBeenCalledTimes(1);
  expect(linkClick.mock.contexts[0].download).toBe(`trace-scoped-trace-graph.${ext}`);
  expect(revoke).toHaveBeenCalledWith('blob:fixture');
});

test.each([false, new Error('network')])('denied or failed verification cannot download (%s)', async (outcome) => {
  const revalidate = outcome instanceof Error
    ? vi.fn().mockRejectedValue(outcome) : vi.fn().mockResolvedValue(outcome);
  start({ isCurrent: () => true, revalidate });
  await act(async () => image.onload());
  expect(revalidate).toHaveBeenCalledTimes(1);
  expect(linkClick).not.toHaveBeenCalled();
  expect(revoke).toHaveBeenCalledWith('blob:fixture');
});

test.each(['scope change', 'unmount'])('late verification is ignored after %s', async (cause) => {
  let current = true;
  let complete;
  const revalidate = vi.fn(() => new Promise((resolve) => { complete = resolve; }));
  const view = start({ isCurrent: () => current, revalidate });
  act(() => { void image.onload(); });
  expect(revalidate).toHaveBeenCalledTimes(1);
  if (cause === 'unmount') {
    view.unmount();
    expect(revalidate.mock.calls[0][0].aborted).toBe(true);
  } else {
    current = false;
  }
  await act(async () => complete(true));
  expect(linkClick).not.toHaveBeenCalled();
  expect(revoke).toHaveBeenCalledTimes(1);
});
