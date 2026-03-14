"""
models/baseline_model.py
Statistical anomaly detection: z-score + IQR fence + rate-of-change + sustained trend.

This is the simplest of the three models, but it's fast, always available,
and interpretable — it can tell you WHY something is anomalous (which rule fired).

Used as 20% weight in the ensemble.
"""
import numpy as np
from typing import Optional


class StatisticalBaselineDetector:
    """
    Four independent rules, each producing a sub-score in [0,1].
    Final score = weighted max of sub-scores.
    """

    def analyze(self, window: list[float]) -> dict:
        """
        Analyze a sliding window of metric values.

        Returns:
            score:     float in [0,1]
            expected:  estimated normal value (running mean)
            method:    which rule(s) fired
        """
        if len(window) < 3:
            return {"score": 0.0, "expected": window[-1] if window else 0.0, "method": "insufficient_data"}

        arr      = np.array(window, dtype=float)
        current  = arr[-1]
        mean     = np.mean(arr[:-1])   # mean of everything except current
        std      = np.std(arr[:-1])

        scores = {}

        # ── Rule 1: Z-score (global) ──────────────────────────
        # How many standard deviations is current from mean?
        if std > 1e-10:
            z = abs(current - mean) / std
            scores["zscore"] = min(1.0, z / 4.0)  # z=4 → score=1.0
        else:
            scores["zscore"] = 0.0

        # ── Rule 2: IQR fence ────────────────────────────────
        # Is current outside [Q1 - 1.5*IQR, Q3 + 1.5*IQR]?
        q1, q3  = np.percentile(arr[:-1], [25, 75])
        iqr     = q3 - q1
        if iqr > 1e-10:
            lower = q1 - 1.5 * iqr
            upper = q3 + 1.5 * iqr
            if current < lower or current > upper:
                distance = max(abs(current - lower), abs(current - upper)) / (iqr + 1e-10)
                scores["iqr"] = min(1.0, distance / 3.0)
            else:
                scores["iqr"] = 0.0
        else:
            scores["iqr"] = 0.0

        # ── Rule 3: Rate of change ────────────────────────────
        # Is the last step unusually large relative to historical volatility?
        if len(arr) >= 2:
            diffs = np.abs(np.diff(arr[:-1]))
            mean_diff = np.mean(diffs) if len(diffs) > 0 else 0.0
            std_diff  = np.std(diffs)  if len(diffs) > 0 else 0.0
            last_diff = abs(arr[-1] - arr[-2])
            if mean_diff > 1e-10:
                roc_z = (last_diff - mean_diff) / (std_diff + 1e-10)
                scores["rate_of_change"] = min(1.0, max(0.0, roc_z / 3.0))
            else:
                scores["rate_of_change"] = 0.0
        else:
            scores["rate_of_change"] = 0.0

        # ── Rule 4: Sustained trend ───────────────────────────
        # Are the last 5 values consistently increasing or decreasing?
        if len(arr) >= 6:
            tail = arr[-6:]
            diffs = np.diff(tail)
            all_up   = np.all(diffs > 0)
            all_down = np.all(diffs < 0)
            if all_up or all_down:
                # Stronger trend = higher score
                total_change = abs(tail[-1] - tail[0])
                range_val    = (np.max(arr[:-1]) - np.min(arr[:-1])) + 1e-10
                scores["trend"] = min(1.0, total_change / range_val)
            else:
                scores["trend"] = 0.0
        else:
            scores["trend"] = 0.0

        # ── Combine ───────────────────────────────────────────
        if not scores:
            return {"score": 0.0, "expected": mean, "method": "none"}

        dominant = max(scores, key=scores.get)
        fired    = [k for k, v in scores.items() if v > 0.3]
        final    = float(max(scores.values()))

        return {
            "score":    final,
            "expected": float(mean),
            "method":   dominant,
            "fired":    fired,
            "sub_scores": {k: round(float(v), 4) for k, v in scores.items()},
        }
