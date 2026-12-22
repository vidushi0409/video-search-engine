# Query sets for the synthetic sample video

Written on 2026-12-22, **before** any of these queries was searched, for the reduced step 4.2
(the real-footage evaluation of DESIGN.md section 13 was not done).

- `synthetic_tuning.csv`: 15 queries with an answer + 5 without. Used to choose
  `min-text-score`. Wording differs from the queries tried in earlier steps.
- `synthetic_check.csv`: 10 with an answer + 5 without. Used **once**, after the minimum scores
  were set, to see whether the choice holds on queries it was not chosen on.

Times are seconds in `storage/videos/sample.mp4` (scene times in `sample_scenes.csv`); an empty
time means the thing never appears. A clip counts as right if it overlaps the time range.
The query photos are made by `evaluation/tune_min_scores.py` itself.
