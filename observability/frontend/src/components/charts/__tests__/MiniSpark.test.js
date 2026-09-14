import { describe, expect, it } from 'vitest';
import { sparkSymbol, sparkSymbolSize } from '../MiniSpark';

describe('MiniSpark single-observation rendering', () => {
  it('shows one honest sample as a marker instead of a blank line', () => {
    expect(sparkSymbol([42])).toBe('circle');
    expect(sparkSymbolSize([42])).toBe(6);
  });

  it('keeps multi-point sparklines as lines without point symbols', () => {
    expect(sparkSymbol([1, 2])).toBe('none');
    expect(sparkSymbolSize([1, 2])).toBe(0);
  });
});
