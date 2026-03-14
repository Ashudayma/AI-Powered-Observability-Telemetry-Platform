#!/usr/bin/env python3
"""
test_sender.py — streams fake metrics to the Telemetry Collector via gRPC.

Usage:
    pip install grpcio grpcio-tools
    cd telemetry-collector/src/main/proto
    python -m grpc_tools.protoc -I. --python_out=../../../../ --grpc_python_out=../../../../ telemetry.proto
    cd ../../../../
    python test_sender.py

To trigger an anomaly, set SPIKE=1:
    SPIKE=1 python test_sender.py
"""
import grpc
import time
import random
import uuid
import os
import sys

# Add generated proto files to path
sys.path.insert(0, '.')

try:
    from telemetry_pb2 import MetricBatch, Metric, ServiceInfo
    from telemetry_pb2_grpc import TelemetryServiceStub
except ImportError:
    print("ERROR: Proto files not generated yet.")
    print("Run from the project root:")
    print("  cd telemetry-collector/src/main/proto")
    print("  python -m grpc_tools.protoc -I. --python_out=../../../../ --grpc_python_out=../../../../ telemetry.proto")
    print("  cd ../../../../")
    sys.exit(1)

SERVICE_ID   = os.getenv("SERVICE_ID",   str(uuid.uuid4()))
SERVICE_NAME = os.getenv("SERVICE_NAME", "test-api-server")
HOST         = os.getenv("HOST",         "test-host-1")
GRPC_TARGET  = os.getenv("GRPC_TARGET",  "localhost:50051")
INTERVAL     = float(os.getenv("INTERVAL", "1.0"))
SPIKE        = os.getenv("SPIKE", "0") == "1"

print(f"Connecting to gRPC at {GRPC_TARGET}")
print(f"Service: {SERVICE_NAME} ({SERVICE_ID})")
print(f"Spike mode: {'ON 🔴' if SPIKE else 'OFF 🟢'}")
print("Streaming metrics... (Ctrl+C to stop)\n")

def make_batch(i: int) -> MetricBatch:
    cpu     = 95.0 + random.uniform(-2, 2) if SPIKE else random.uniform(20, 60)
    latency = 800.0 + random.uniform(-50, 50) if SPIKE else random.uniform(20, 120)
    errors  = random.uniform(8, 12) if SPIKE else random.uniform(0, 1.5)

    return MetricBatch(
        service_id=SERVICE_ID,
        service_name=SERVICE_NAME,
        host=HOST,
        environment="production",
        timestamp_ms=int(time.time() * 1000),
        metrics=[
            Metric(metric_name="cpu_usage",      value=cpu,                        unit="percent"),
            Metric(metric_name="memory_usage",   value=random.uniform(40, 75),     unit="percent"),
            Metric(metric_name="latency_p99",    value=latency,                    unit="ms"),
            Metric(metric_name="latency_p95",    value=latency * 0.85,             unit="ms"),
            Metric(metric_name="request_rate",   value=random.uniform(100, 500),   unit="req/s"),
            Metric(metric_name="error_rate",     value=errors,                     unit="percent"),
            Metric(metric_name="active_threads", value=random.uniform(20, 80),     unit="count"),
            Metric(metric_name="db_connections", value=random.uniform(5, 30),      unit="count"),
            Metric(metric_name="gc_pause_ms",    value=random.uniform(5, 50),      unit="ms"),
        ]
    )

def stream_generator():
    for i in range(9999999):
        yield make_batch(i)
        time.sleep(INTERVAL)

channel = grpc.insecure_channel(GRPC_TARGET)
stub    = TelemetryServiceStub(channel)

try:
    for ack in stub.StreamMetrics(stream_generator()):
        status = "✓" if ack.success else "✗"
        print(f"{status} Ack: stored={ack.metrics_stored} msg={ack.message} ts={ack.timestamp_ms}")
except KeyboardInterrupt:
    print("\nStopped.")
except grpc.RpcError as e:
    print(f"gRPC error: {e.code()} — {e.details()}")
    print(f"\nIs the telemetry-collector running? Check: docker compose ps")
