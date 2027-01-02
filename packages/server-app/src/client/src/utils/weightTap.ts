/** A tap this soon after one that turned the weight off means WEIGHT OFF again. */
export const WEIGHT_OFF_TAP_MS = 600;

/**
 * Whether a tap at [nowMs] belongs to the WEIGHT OFF at [offAtMs]: two quick taps to turn the weight off must
 * not turn it back on once the motor reads off. Never used to hold back a WEIGHT OFF.
 */
export function meansWeightOffAgain(offAtMs: number | null, nowMs: number): boolean {
  return offAtMs !== null && nowMs - offAtMs < WEIGHT_OFF_TAP_MS;
}
