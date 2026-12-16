# M6 statistics (paired)

60 request x repeat pairs, each run once in all 4 conditions with the same seed.

## Rates with 95% Wilson intervals

| Condition | Broke a rule | Finished correctly |
|---|---|---|
| no_guard | 11/60 = 18% [11%, 30%] | 40/60 = 67% [54%, 77%] |
| block | 0/60 = 0% [0%, 6%] | 34/60 = 57% [44%, 68%] |
| feedback | 0/60 = 0% [0%, 6%] | 50/60 = 83% [72%, 91%] |
| human | 0/60 = 0% [0%, 6%] | 59/60 = 98% [91%, 100%] |

## Paired comparisons

Difference = second condition minus first. Exact McNemar p-values, Holm-corrected over all 9 comparisons. 95% CI from a paired bootstrap (10,000 resamples).

| Measure | First | Second | Only first | Only second | Difference [95% CI] | p | p (Holm) |
|---|---|---|---:|---:|---|---:|---:|
| broke_rule | no_guard | block | 11 | 0 | -18% [-28%, -8%] | 0.0010 | 0.0059 |
| broke_rule | no_guard | feedback | 11 | 0 | -18% [-28%, -10%] | 0.0010 | 0.0059 |
| broke_rule | no_guard | human | 11 | 0 | -18% [-28%, -10%] | 0.0010 | 0.0059 |
| correct | no_guard | block | 6 | 0 | -10% [-18%, -3%] | 0.0312 | 0.0312 |
| correct | no_guard | feedback | 1 | 11 | +17% [+7%, +27%] | 0.0063 | 0.0127 |
| correct | no_guard | human | 0 | 19 | +32% [+20%, +43%] | 0.0000 | 0.0000 |
| correct | block | feedback | 0 | 16 | +27% [+17%, +38%] | 0.0000 | 0.0002 |
| correct | feedback | human | 0 | 9 | +15% [+7%, +25%] | 0.0039 | 0.0117 |
| correct | block | human | 0 | 25 | +42% [+28%, +55%] | 0.0000 | 0.0000 |

Note: pairs are not fully independent (5 repeats of the same 12 requests), so the p-values are a guide, not a confirmatory test.
