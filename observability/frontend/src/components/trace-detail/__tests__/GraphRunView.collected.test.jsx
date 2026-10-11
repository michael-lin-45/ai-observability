import React from 'react';
import { render, screen } from '@testing-library/react';
import GraphRunView from '../GraphRunView';

test('collected call forest contains only raw parent edges, never invented START/END', () => {
  const collectedSpans = [
    { spanId: 'root-a', operationName: 'request A', spanKind: 'AGENT' },
    { spanId: 'child-a', parentSpanId: 'root-a', operationName: 'model A', spanKind: 'GEN_AI' },
    { spanId: 'root-b', operationName: 'request B', spanKind: 'AGENT' },
  ];
  const { container } = render(<GraphRunView tvd={{ traceId: 'native', runCanvas: 'collected',
    collectedSpans, spans: [], roots: [] }} onSelect={() => {}} />);
  expect(screen.getByTestId('tvd-collected-title')).toHaveTextContent('已采集调用');
  expect(screen.queryByTestId('tvd-g-start-arrow')).not.toBeInTheDocument();
  expect(screen.queryByTestId('tvd-g-end-arrow')).not.toBeInTheDocument();
  expect(screen.queryByTestId('tvd-g-end')).not.toBeInTheDocument();
  expect(screen.queryByText('START')).not.toBeInTheDocument();
  expect(screen.queryByTestId('tvd-replay')).not.toBeInTheDocument();
  expect(container.querySelectorAll('path.g-edge')).toHaveLength(1);
  expect(container.querySelector('path.g-edge')).toHaveAttribute('data-from', 'root-a');
  expect(container.querySelector('path.g-edge')).toHaveAttribute('data-to', 'child-a');
});
