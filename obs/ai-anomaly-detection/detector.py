"""
ai-anomaly-detection/detector.py

FastAPI service — AI anomaly detection engine.
Called by the Java Processing Service via HTTP POST /detect.
Publishes anomaly events to Kafka → Alert Service consumes them.

Three models run in parallel per metric window:
  1. Isolation Forest (scikit-learn)  — 40% weight
  2. LSTM Autoencoder (PyTorch)       — 40% weight
  3. Statistical Baseline             — 20% weight

WHY PYTHON FOR THE AI LAYER?
  PyTorch and scikit-learn are Python-native.
  Java calls this over HTTP — clean language boundary.
  The Java processing service doesn't need to know about ML internals.
"""
import asyncio
import json
import logging
import os
from datetime import datetime, timezone
from typing import Optional

import uvicorn
from confluent_kafka import Producer
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel

from models.baseline_model import StatisticalBaselineDetector
from models.isolation_forest import IsolationForestDetector
from models.lstm_autoencoder import LSTMAutoencoderDetector
from root_cause_analyzer import RootCauseAnalyzer

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s — %(message)s"
)
log = logging.getLogger("ai-detector")

app = FastAPI(title="AI Anomaly Detection Service", version="1.0.0")

# ── Model singletons (created once at startup) ────────────
iso_forest = IsolationForestDetector()
lstm_model  = LSTMAutoencoderDetector()
baseline    = StatisticalBaselineDetector()
rca         = RootCauseAnalyzer()

# ── Kafka producer ─────────────────────────────────────────
_producer = Producer({
    "bootstrap.servers": os.getenv("KAFKA_BOOTSTRAP_SERVERS", "localhost:9092"),
    "acks":              "all",
    "retries":           3,
})
ANOMALY_TOPIC = os.getenv("KAFKA_TOPIC_ANOMALIES", "anomalies.detected")

# ── Thresholds (configurable via env) ─────────────────────
IF_THRESHOLD   = float(os.getenv("MODEL_THRESHOLD_IF",   "0.65"))
LSTM_THRESHOLD = float(os.getenv("MODEL_THRESHOLD_LSTM", "0.70"))
BASE_THRESHOLD = float(os.getenv("MODEL_THRESHOLD_BASE", "0.60"))
RCA_THRESHOLD  = float(os.getenv("RCA_THRESHOLD",        "0.75"))


# ── Pydantic schemas ───────────────────────────────────────
class DetectRequest(BaseModel):
    service_id:     str
    service_name:   str
    environment:    str = "production"
    metric_windows: dict[str, list[float]]

class AnomalyDetail(BaseModel):
    metric_name:    str
    anomaly_score:  float
    severity:       str
    model_used:     str
    expected_value: Optional[float] = None
    actual_value:   float
    description:    str
    root_cause:     Optional[str] = None

class DetectResponse(BaseModel):
    service_id:  str
    anomalies:   list[AnomalyDetail]
    detected_at: str


def _classify_severity(score: float) -> str:
    if score >= 0.90: return "critical"
    if score >= 0.75: return "high"
    if score >= 0.55: return "medium"
    return "low"


@app.post("/detect", response_model=DetectResponse)
async def detect(req: DetectRequest) -> DetectResponse:
    """
    Main detection endpoint. Called by Java processing-service for every metric batch.
    Runs three models in parallel per metric, computes weighted ensemble score.
    """
    anomalies: list[AnomalyDetail] = []

    for metric_name, window in req.metric_windows.items():
        if len(window) < 5:
            continue

        current = window[-1]

        # Run all three models concurrently (asyncio.gather → parallel execution)
        if_score, lstm_score, base_result = await asyncio.gather(
            asyncio.to_thread(iso_forest.score, window, metric_name),
            asyncio.to_thread(lstm_model.score,  window, metric_name),
            asyncio.to_thread(baseline.analyze,  window),
        )

        base_score = base_result["score"]

        # Weighted ensemble
        ensemble = 0.40 * if_score + 0.40 * lstm_score + 0.20 * base_score

        # Only report if at least one model crossed its threshold
        models_fired = []
        if if_score   >= IF_THRESHOLD:   models_fired.append("isolation_forest")
        if lstm_score >= LSTM_THRESHOLD: models_fired.append("lstm_autoencoder")
        if base_score >= BASE_THRESHOLD: models_fired.append("statistical_baseline")

        if not models_fired:
            continue

        # Root Cause Analysis for high-confidence anomalies
        root_cause_text = None
        if ensemble >= RCA_THRESHOLD:
            root_cause_text = await asyncio.to_thread(
                rca.analyze,
                service_id=req.service_id,
                metric_name=metric_name,
                window=window,
                score=ensemble,
            )

        severity    = _classify_severity(ensemble)
        expected    = base_result.get("expected", 0.0)
        description = (
            f"{metric_name} on {req.service_name}: current={current:.3f}, "
            f"expected≈{expected:.3f}, score={ensemble:.3f}. "
            f"Models fired: {', '.join(models_fired)}."
        )

        anomalies.append(AnomalyDetail(
            metric_name=metric_name,
            anomaly_score=round(ensemble, 4),
            severity=severity,
            model_used="+".join(models_fired),
            expected_value=round(expected, 4),
            actual_value=round(current, 4),
            description=description,
            root_cause=root_cause_text,
        ))

        log.warning("ANOMALY [%s] svc=%s metric=%s if=%.3f lstm=%.3f base=%.3f ensemble=%.3f",
                    severity, req.service_name, metric_name,
                    if_score, lstm_score, base_score, ensemble)

    # Publish to Kafka if any anomalies found
    if anomalies:
        payload = {
            "service_id":   req.service_id,
            "service_name": req.service_name,
            "environment":  req.environment,
            "anomalies":    [a.model_dump() for a in anomalies],
            "detected_at":  datetime.now(timezone.utc).isoformat(),
        }
        try:
            _producer.produce(
                ANOMALY_TOPIC,
                key=req.service_id,
                value=json.dumps(payload),
                callback=lambda err, msg: log.error("Kafka error: %s", err) if err else None,
            )
            _producer.poll(0)
        except Exception as e:
            log.error("Kafka publish error: %s", e)

    return DetectResponse(
        service_id=req.service_id,
        anomalies=anomalies,
        detected_at=datetime.now(timezone.utc).isoformat(),
    )


@app.get("/health")
async def health():
    return {
        "status": "ok",
        "models": ["isolation_forest", "lstm_autoencoder", "statistical_baseline"],
    }


@app.get("/")
async def root():
    return {"service": "AI Anomaly Detection", "version": "1.0.0", "status": "running"}


if __name__ == "__main__":
    uvicorn.run(
        "detector:app",
        host="0.0.0.0",
        port=int(os.getenv("ANOMALY_SERVICE_PORT", "8001")),
        workers=int(os.getenv("ANOMALY_SERVICE_WORKERS", "2")),
        log_level="info",
    )
