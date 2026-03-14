# AI Observability Platform — Java Edition

Complete end-to-end observability platform with Java microservices and Python AI models.

## Architecture

```
Services → gRPC → Java Telemetry Collector → Kafka → Java Processing Service
  → PostgreSQL + Redis → Python AI Anomaly Detection → Kafka
  → Java Alert Service (Slack / Email)
  → Java Backend API (REST + WebSocket)
  → React Dashboard
```

## Stack

| Service | Language | Framework | Port |
|---|---|---|---|
| Telemetry Collector | Java 21 | Spring Boot + gRPC (net.devh) | 50051 (gRPC), 8080 (health) |
| Processing Service  | Java 21 | Spring Boot + Kafka + JPA | 8082 |
| Alert Service       | Java 21 | Spring Boot + Mail | 8083 |
| Backend API         | Java 21 | Spring Boot + WebSocket | 8000 |
| AI Anomaly Detection| Python 3.11 | FastAPI + PyTorch + sklearn | 8001 |
| Dashboard           | React 18 | Recharts | 3000 |
| PostgreSQL          | — | postgres:15 | 5432 |
| Redis               | — | redis:7 | 6379 |
| Kafka               | — | confluent 7.5 | 29092 (external) |

## Quick Start

### 1. Prerequisites

```bash
# Docker + Docker Compose
sudo apt update && sudo apt install -y docker.io docker-compose-plugin
sudo usermod -aG docker $USER && newgrp docker

# Verify
docker --version        # 24+
docker compose version  # 2+
```

### 2. Configure

```bash
cp .env.example .env
# Edit .env — add Slack webhook and/or Gmail app password (optional)
```

### 3. Start everything

```bash
docker compose --env-file .env up --build -d
```

First run takes 5–15 minutes (downloads base images, compiles Java, installs Python packages).

### 4. Verify

```bash
docker compose ps      # all should show 'Up' or 'healthy'
docker compose logs -f # watch logs
```

### 5. Open Dashboard

```
http://localhost:3000          — React Dashboard
http://localhost:8000/api/v1/services   — REST API
http://localhost:8001/docs     — AI Service API docs
```

## Send Test Data

### Generate proto client

```bash
pip install grpcio grpcio-tools
cd telemetry-collector/src/main/proto
python -m grpc_tools.protoc -I. \
  --python_out=../../../../ \
  --grpc_python_out=../../../../ \
  telemetry.proto
cd ../../../../
```

### Stream normal metrics

```bash
python test_sender.py
```

### Trigger anomaly (spike CPU + latency)

```bash
SPIKE=1 python test_sender.py
```

The AI will detect the anomaly within 30–60 seconds (needs a window of data first).
You'll see it appear in the dashboard Anomaly Feed. If Slack/email is configured,
an alert is sent.

## Port Reference

| What | URL |
|---|---|
| Dashboard | http://localhost:3000 |
| Backend REST API | http://localhost:8000/api/v1/ |
| Backend WebSocket | ws://localhost:8000/ws/dashboard |
| AI Detection API | http://localhost:8001/docs |
| gRPC Collector | localhost:50051 |
| PostgreSQL | localhost:5432 |
| Redis | localhost:6379 |
| Kafka (external) | localhost:29092 |

## Useful Commands

```bash
# Restart a single service (without rebuilding)
docker compose restart processing-service

# Rebuild and restart one service
docker compose up --build -d processing-service

# View logs from one service
docker compose logs -f anomaly-detection

# Stop all (keep data)
docker compose down

# Full reset (delete all data)
docker compose down -v

# Maintenance: drop old metric partitions (run periodically)
docker exec -it $(docker compose ps -q postgres) \
  psql -U obs_user -d observability \
  -c "SELECT drop_old_metric_partitions(7);"
```

## Project Structure

```
observability-java/
├── telemetry-collector/     Java gRPC server (port 50051)
├── processing-service/      Java Kafka consumer + DB writer (port 8082)
├── alert-service/           Java Slack/Email alerter (port 8083)
├── backend-api/             Java REST API + WebSocket (port 8000)
├── ai-anomaly-detection/    Python FastAPI + ML models (port 8001)
├── dashboard/               React dashboard (port 3000)
├── infra/init.sql           PostgreSQL schema + partitioning
├── docker-compose.yml       Full orchestration
├── .env.example             Config template
└── test_sender.py           gRPC test client
```
