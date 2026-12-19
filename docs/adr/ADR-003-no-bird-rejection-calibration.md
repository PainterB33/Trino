# ADR-003 · Rejection via `no_bird` class, temperature and validation-only threshold

Status: accepted

## Context

The classifier outputs N+1 logits: N album species (alphabetical eBird
codes) plus a `no_bird` class trained on negatives (ESC-50 non-bird folds,
MUSAN music/speech, synthetic silence/noise). The app must answer "not
sure" for non-bird sounds and must never tune thresholds on test data.

## Decision

Rejection is a **class-based** policy, not a separate detector: the model
learns `no_bird` as an explicit (N+1)-th class during training. Confidence
is calibrated with a single temperature T fitted on validation logits by
minimizing NLL. Acceptance requires **both** conditions on the
temperature-scaled softmax: `argmax != no_bird` **and** the top species
probability ≥ τ.

τ is chosen on validation only — the smallest value whose false-acceptance
rate on validation negatives (ESC-50 fold 4, MUSAN val, synthetics) stays
≤5%, tie-broken by maximum bird coverage. For exp-04: T = 0.7531,
τ = 0.458182, ECE = 0.0152. The test negatives were evaluated once: overall
false acceptance 5.41% ≤ 10%; bird coverage 90.1%.

The app implements this policy in `:core` (`RecognitionPolicy`), reads T and
τ from `model_meta.json`, and smooths probabilities over the last 3
windows before deciding. No test-set score ever influenced τ.

## Consequences

- The policy is auditable: every number lives in `calibration.json` /
  `model_meta.json`.
- If future field data shows false acceptances above 10%, the fix is
  retraining with more/better negatives — never re-tuning τ on test.
- `no_bird` occupies one of 62 output slots; species metrics drop that
  column and are computed over the N album species only.
