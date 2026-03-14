"""
models/lstm_autoencoder.py
LSTM Autoencoder for time-series anomaly detection.

How it works:
  The model is trained to RECONSTRUCT normal sequences.
  Encoder: LSTM compresses the input window → latent vector
  Bottleneck: linear layer reduces → then expands back
  Decoder: LSTM reconstructs the original sequence

  Reconstruction error = MSE between input and output.
  If the model can't reconstruct a sequence, it's anomalous.
  The detection threshold = 95th percentile of training errors.

Why LSTM?
  Standard autoencoders treat each timestep independently.
  LSTM remembers the sequence (time dependency), so it catches
  pattern anomalies that look normal point-by-point but are
  wrong as a sequence (e.g. unusual oscillation, phase shift).
"""
import os
import threading
import numpy as np
from collections import deque
from typing import Optional

import torch
import torch.nn as nn


class LSTMAutoencoder(nn.Module):
    """PyTorch model: Encoder → Bottleneck → Decoder"""

    def __init__(self, input_size=1, hidden_size=32, num_layers=2, seq_len=30):
        super().__init__()
        self.seq_len    = seq_len
        self.hidden     = hidden_size

        # Encoder: sequence → context vector
        self.encoder = nn.LSTM(
            input_size=input_size, hidden_size=hidden_size,
            num_layers=num_layers, batch_first=True, dropout=0.1
        )
        # Bottleneck: compress then expand
        self.bottleneck_down = nn.Linear(hidden_size, hidden_size // 2)
        self.bottleneck_up   = nn.Linear(hidden_size // 2, hidden_size)
        # Decoder: context vector → sequence
        self.decoder = nn.LSTM(
            input_size=hidden_size, hidden_size=hidden_size,
            num_layers=num_layers, batch_first=True, dropout=0.1
        )
        self.output_layer = nn.Linear(hidden_size, input_size)

    def forward(self, x):
        # x shape: (batch, seq_len, input_size)
        _, (hidden, _) = self.encoder(x)
        context = hidden[-1]                          # (batch, hidden)
        context = torch.relu(self.bottleneck_down(context))
        context = torch.relu(self.bottleneck_up(context))
        # Repeat context for each timestep
        repeated = context.unsqueeze(1).repeat(1, self.seq_len, 1)  # (batch, seq_len, hidden)
        decoded, _ = self.decoder(repeated)
        return self.output_layer(decoded)             # (batch, seq_len, input_size)


class LSTMAutoencoderDetector:
    """
    Wraps LSTMAutoencoder with online training and inference.
    Training runs in a background thread to avoid blocking requests.
    """

    SEQ_LEN       = 30
    MIN_TRAIN     = 100   # windows needed before first training
    RETRAIN_EVERY = 300
    MODEL_DIR     = os.getenv("LSTM_MODEL_DIR", "/tmp/lstm_models")
    DEVICE        = "cpu"  # CPU only in container; switch to "cuda" if GPU available

    def __init__(self):
        self._models:     dict = {}          # metric_name → LSTMAutoencoder
        self._thresholds: dict = {}          # metric_name → float
        self._buffers:    dict = {}          # metric_name → deque of sequences
        self._counts:     dict = {}          # metric_name → int
        self._lock = threading.Lock()
        self._training = threading.Event()
        os.makedirs(self.MODEL_DIR, exist_ok=True)

    def score(self, window: list[float], metric_name: str = "default") -> float:
        """
        Returns anomaly score in [0, 1].
        """
        if len(window) < self.SEQ_LEN:
            # Pad with mean if window is shorter than expected
            pad_val = np.mean(window) if window else 0.0
            window  = [pad_val] * (self.SEQ_LEN - len(window)) + list(window)

        window = window[-self.SEQ_LEN:]

        with self._lock:
            if metric_name not in self._buffers:
                self._buffers[metric_name] = deque(maxlen=2000)
                self._counts[metric_name]  = 0

            self._buffers[metric_name].append(window)
            self._counts[metric_name] += 1
            count = self._counts[metric_name]

            model     = self._models.get(metric_name)
            threshold = self._thresholds.get(metric_name, None)

            should_train = (
                (model is None and count >= self.MIN_TRAIN) or
                (model is not None and count % self.RETRAIN_EVERY == 0)
            )

        if should_train and not self._training.is_set():
            t = threading.Thread(target=self._train_bg, args=(metric_name,), daemon=True)
            t.start()

        if model is None or threshold is None:
            return self._fallback(window)

        return self._infer(model, threshold, window)

    def _infer(self, model: LSTMAutoencoder, threshold: float, window: list[float]) -> float:
        """Compute reconstruction error → normalize to [0,1]"""
        model.eval()
        with torch.no_grad():
            x   = self._to_tensor(window)
            out = model(x)
            mse = float(torch.mean((x - out) ** 2).item())
        # Normalize: error at threshold → 0.7, 3× threshold → 1.0
        score = min(1.0, mse / (threshold + 1e-10))
        return float(score)

    def _train_bg(self, metric_name: str):
        """Background training thread — doesn't block inference."""
        self._training.set()
        try:
            with self._lock:
                buf = list(self._buffers[metric_name])
            if len(buf) < self.MIN_TRAIN:
                return

            X = torch.tensor(buf, dtype=torch.float32).unsqueeze(-1)  # (N, seq, 1)
            model = LSTMAutoencoder(seq_len=self.SEQ_LEN).to(self.DEVICE)
            optimizer = torch.optim.Adam(model.parameters(), lr=1e-3)
            criterion = nn.MSELoss()

            model.train()
            for epoch in range(50):
                perm = torch.randperm(len(X))
                for i in range(0, len(X), 32):
                    batch = X[perm[i:i+32]].to(self.DEVICE)
                    optimizer.zero_grad()
                    loss = criterion(model(batch), batch)
                    loss.backward()
                    optimizer.step()

            # Compute threshold = 95th percentile of training errors
            model.eval()
            errors = []
            with torch.no_grad():
                for i in range(0, len(X), 64):
                    batch = X[i:i+64]
                    e = torch.mean((model(batch) - batch) ** 2, dim=(1, 2))
                    errors.extend(e.tolist())
            threshold = float(np.percentile(errors, 95))

            with self._lock:
                self._models[metric_name]     = model
                self._thresholds[metric_name] = threshold

            # Persist model
            path = os.path.join(self.MODEL_DIR, f"lstm_{metric_name}.pt")
            torch.save({"state": model.state_dict(), "threshold": threshold}, path)

        except Exception:
            pass
        finally:
            self._training.clear()

    def _to_tensor(self, window: list[float]) -> torch.Tensor:
        # normalize to [0,1] range
        arr  = np.array(window, dtype=float)
        mn   = arr.min(); mx = arr.max()
        if mx > mn:
            arr = (arr - mn) / (mx - mn)
        return torch.tensor(arr, dtype=torch.float32).unsqueeze(0).unsqueeze(-1)

    def _fallback(self, window: list[float]) -> float:
        arr = np.array(window)
        if len(arr) < 2:
            return 0.0
        z = abs(arr[-1] - np.mean(arr[:-1])) / (np.std(arr[:-1]) + 1e-10)
        return float(min(1.0, z / 4.0))
