import React from 'react';
import { render, screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import InsightEvidenceLine from '../InsightEvidenceLine';

test('shows governed metric provenance and waiting state without a fake value', () => {
  render(
    <InsightEvidenceLine
      evidence={{
        metricIds: ['QLT-025'],
        sourceStatus: 'WAITING_SOURCE',
        source: 'evaluation-system',
        sampleSize: 0,
      }}
      value={94.2}
      suffix="%"
    />,
  );

  expect(screen.getByText('QLT-025')).toBeInTheDocument();
  expect(screen.getByText('等待外部数据源')).toBeInTheDocument();
  expect(screen.queryByText('94.2%')).not.toBeInTheDocument();
  expect(screen.getByText(/evaluation-system/)).toBeInTheDocument();
});
