import { describe, expect, it } from 'vitest';
import { meansWeightOffAgain, WEIGHT_OFF_TAP_MS } from '../src/client/src/utils/weightTap';

describe('a tap soon after WEIGHT OFF', () => {
  it('means WEIGHT OFF again', () => {
    expect(meansWeightOffAgain(1_000, 1_000)).toBe(true);
    expect(meansWeightOffAgain(1_000, 1_000 + WEIGHT_OFF_TAP_MS - 1)).toBe(true);
  });

  it('is a tap of its own later, or with no WEIGHT OFF before it', () => {
    expect(meansWeightOffAgain(1_000, 1_000 + WEIGHT_OFF_TAP_MS)).toBe(false);
    expect(meansWeightOffAgain(null, 1_000)).toBe(false);
  });
});
