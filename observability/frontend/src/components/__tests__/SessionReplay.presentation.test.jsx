import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import SessionPresentation from '../SessionPresentation';
import { normalizePresentation } from '../../api/normalizers';

const governedPresentation = {
  schema_version: '1',
  capture_state: 'CAPTURED',
  first_body_ms: 150,
  segments: [
    { kind: 'THINK', offset_ms: 40, summary: '已收到独立思考事件' },
    { kind: 'BODY', offset_ms: 150 },
  ],
  truncated: false,
};

describe('SessionPresentation', () => {
  it('renders the governed THINK summary and BODY timing without raw reasoning', () => {
    render(<SessionPresentation turn={{ presentation: governedPresentation }} />);
    expect(screen.getByText(/独立思考 · 40 ms/)).toBeInTheDocument();
    expect(screen.getByText(/已收到独立思考事件/)).toBeInTheDocument();
    expect(screen.getByText(/正文首字 · 150 ms/)).toBeInTheDocument();
    expect(screen.getByText(/安全摘要，非完整推理原文/)).toBeInTheDocument();
    expect(screen.queryByText(/reasoning/i)).not.toBeInTheDocument();
  });

  it('renders nothing for turns without a presentation', () => {
    const { container } = render(<SessionPresentation turn={{}} />);
    expect(container).toBeEmptyDOMElement();
  });

  it('normalizer rejects off-contract shapes instead of labelling body as THINK', () => {
    expect(normalizePresentation({})).toBeNull();
    expect(normalizePresentation({ presentation: { ...governedPresentation, schema_version: '2' } })).toBeNull();
    const bodyWithSummary = {
      schema_version: '1', capture_state: 'CAPTURED', truncated: false,
      segments: [{ kind: 'BODY', offset_ms: 1, summary: '已收到独立思考事件' }],
    };
    expect(normalizePresentation({ presentation: bodyWithSummary })).toBeNull();
    const inventedThink = {
      schema_version: '1', capture_state: 'CAPTURED', truncated: false,
      segments: [{ kind: 'THINK', offset_ms: 1, summary: '用户想转账' }],
    };
    expect(normalizePresentation({ presentation: inventedThink })).toBeNull();
    const fractional = {
      schema_version: '1', capture_state: 'CAPTURED', truncated: false,
      segments: [{ kind: 'BODY', offset_ms: 1.5 }],
    };
    expect(normalizePresentation({ presentation: fractional })).toBeNull();
  });

  it('keeps real zero and truncation metadata', () => {
    const truncated = {
      schema_version: '1', capture_state: 'CAPTURED', truncated: true, think_events: 9,
      segments: [{ kind: 'BODY', offset_ms: 0 }],
    };
    const normalized = normalizePresentation({ presentation: truncated });
    expect(normalized.segments[0].offsetMs).toBe(0);
    expect(normalized.thinkEvents).toBe(9);
  });
});
