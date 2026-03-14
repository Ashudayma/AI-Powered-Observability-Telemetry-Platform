"""
models/isolation_forest.py
Isolation Forest anomaly detector using scikit-learn.

How Isolation Forest works:
  It builds random trees that try to "isolate" data points by splitting on random
  features at random thresholds. Normal points need many splits to isolate (they
  blend in with others). Anomalous points are isolated quickly (they're far from
  the rest). Short path length → high anomaly score.

Feature engineering:
  Raw values are poor inputs for IF. We engineer 8 features from the window:
  z-score, local z-score, rate of change, IQR score, percentile rank, trend slope,
  coefficient of variation, deviation from median. This makes IF sensitive to
  different types of anomalies (spikes, drifts, pattern breaks).
"""
import numpy as np
import threading
import os
import pickle
from collections import defaultdict
from typing import Optional


class IsolationForestDetector:
    """
    Per-metric Isolation Forest models with online retraining.
    A new model is trained when enough samples have accumulated.
    Heuristic z-score fallback before training.
    """

    MIN_TRAIN_SAMPLES  = 50   # minimum samples before first training
    RETRAIN_EVERY      = 200  # retrain every N new samples
    MODEL_DIR          = os.getenv("IF_MODEL_DIR", "/tmp/if_models")

    def __init__(self):
        from sklearn.ensemble import IsolationForest
        self._IsolationForest = IsolationForest
        self._models:   dict = {}       # metric_name → fitted model
        self._buffers:  dict = defaultdict(list)   # metric_name → list of windows
        self._counts:   dict = defaultdict(int)    # metric_name → total seen
        self._lock = threading.Lock()
        os.makedirs(self.MODEL_DIR, exist_ok=True)

    def score(self, window: list[float], metric_name: str = "default") -> float:
        """
        Return anomaly score in [0, 1].
        0 = completely normal, 1 = extreme anomaly.
        """
        if len(window) < 5:
            return 0.0

        features = self._extract_features(window)
        if features is None:
            return 0.0

        with self._lock:
            # Accumulate training buffer
            self._buffers[metric_name].append(features)
            self._counts[metric_name] += 1
            count = self._counts[metric_name]

            model = self._models.get(metric_name)

            # Retrain if enough new data
            if count % self.RETRAIN_EVERY == 0 or \
               (model is None and count >= self.MIN_TRAIN_SAMPLES):
                self._train(metric_name)
                model = self._models.get(metric_name)

        if model is None:
            # Fallback: simple z-score before model is trained
            return self._zscore_fallback(window)

        try:
            feat_array = np.array(features).reshape(1, -1)
            # decision_function returns negative values for anomalies
            raw = model.decision_function(feat_array)[0]
            # normalize: typical range is [-0.5, 0.5], flip and scale
            score = float(np.clip(0.5 - raw, 0.0, 1.0))
            return score
        except Exception:
            return self._zscore_fallback(window)

    # ── Feature engineering ───────────────────────────────────
    def _extract_features(self, window: list[float]) -> Optional[list]:
        arr = np.array(window, dtype=float)
        if len(arr) < 5:
            return None
        current = arr[-1]
        mean    = np.mean(arr)
        std     = np.std(arr) + 1e-10
        median  = np.median(arr)

        # 1. Global z-score
        zscore = (current - mean) / std

        # 2. Local z-score (last 10 points)
        local = arr[-min(10, len(arr)):]
        l_mean = np.mean(local[:-1]) if len(local) > 1 else mean
        l_std  = np.std(local[:-1])  + 1e-10
        local_z = (current - l_mean) / l_std

        # 3. Rate of change
        roc = (arr[-1] - arr[-2]) / (abs(arr[-2]) + 1e-10) if len(arr) >= 2 else 0.0

        # 4. IQR score
        q1, q3 = np.percentile(arr, [25, 75])
        iqr = q3 - q1 + 1e-10
        iqr_score = max(0.0, (current - q3) / iqr) if current > q3 else \
                    max(0.0, (q1 - current) / iqr)

        # 5. Percentile rank
        pctile = float(np.sum(arr <= current)) / len(arr)

        # 6. Trend slope (linear regression coefficient)
        x = np.arange(len(arr), dtype=float)
        slope = float(np.polyfit(x, arr, 1)[0]) if len(arr) >= 2 else 0.0

        # 7. Coefficient of variation
        cv = std / (abs(mean) + 1e-10)

        # 8. Deviation from median
        dev_median = (current - median) / (std + 1e-10)

        return [zscore, local_z, roc, iqr_score, pctile, slope, cv, dev_median]

    def _train(self, metric_name: str):
        """Train (or retrain) the IF model for one metric."""
        buf = self._buffers[metric_name]
        if len(buf) < self.MIN_TRAIN_SAMPLES:
            return
        X = np.array(buf)
        try:
            model = self._IsolationForest(
                n_estimators=100,
                contamination=0.05,
                random_state=42,
                n_jobs=-1
            )
            model.fit(X)
            self._models[metric_name] = model
            # Persist to disk
            path = os.path.join(self.MODEL_DIR, f"if_{metric_name}.pkl")
            with open(path, "wb") as f:
                pickle.dump(model, f)
        except Exception as e:
            pass  # log in production

    def _zscore_fallback(self, window: list[float]) -> float:
        arr = np.array(window)
        if len(arr) < 2:
            return 0.0
        z = abs(arr[-1] - np.mean(arr[:-1])) / (np.std(arr[:-1]) + 1e-10)
        return float(min(1.0, z / 4.0))
