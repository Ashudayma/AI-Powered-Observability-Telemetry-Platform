-- ─────────────────────────────────────────────────────────────────────
--  AI Observability Platform — PostgreSQL Schema
--  infra/init.sql
--
--  Executed automatically by postgres Docker image on first startup.
--  Subsequent starts skip this file (data volume already initialised).
-- ─────────────────────────────────────────────────────────────────────

CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- ── services ─────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS services (
    id          VARCHAR(36)  PRIMARY KEY DEFAULT gen_random_uuid()::text,
    name        VARCHAR(255) NOT NULL UNIQUE,
    host        VARCHAR(255) NOT NULL,
    environment VARCHAR(50)  NOT NULL DEFAULT 'production',
    last_seen   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_services_last_seen ON services (last_seen DESC);

-- Seed 4 example services
INSERT INTO services (id, name, host, environment) VALUES
    ('aaaaaaaa-0000-0000-0000-000000000001', 'api-gateway',       'api-host-1',  'production'),
    ('aaaaaaaa-0000-0000-0000-000000000002', 'order-service',     'order-host-1','production'),
    ('aaaaaaaa-0000-0000-0000-000000000003', 'payment-service',   'pay-host-1',  'production'),
    ('aaaaaaaa-0000-0000-0000-000000000004', 'inventory-service', 'inv-host-1',  'staging')
ON CONFLICT (name) DO NOTHING;

-- ── metrics (time-series, partitioned by day) ─────────────────────
CREATE TABLE IF NOT EXISTS metrics (
    id          BIGSERIAL,
    service_id  VARCHAR(36)  NOT NULL,
    metric_name VARCHAR(100) NOT NULL,
    value       DOUBLE PRECISION NOT NULL,
    unit        VARCHAR(20),
    labels      TEXT,
    timestamp   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (id, timestamp)
) PARTITION BY RANGE (timestamp);

-- Create partitions for the next 7 days automatically
DO $$
DECLARE
    dt     DATE;
    tname  TEXT;
    tstart TEXT;
    tend   TEXT;
BEGIN
    FOR i IN 0..6 LOOP
        dt     := CURRENT_DATE + i;
        tname  := 'metrics_' || TO_CHAR(dt, 'YYYY_MM_DD');
        tstart := TO_CHAR(dt,   'YYYY-MM-DD');
        tend   := TO_CHAR(dt+1, 'YYYY-MM-DD');

        IF NOT EXISTS (
            SELECT 1 FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE c.relname = tname AND n.nspname = 'public'
        ) THEN
            EXECUTE format(
                'CREATE TABLE %I PARTITION OF metrics FOR VALUES FROM (%L) TO (%L)',
                tname, tstart, tend
            );
        END IF;
    END LOOP;
END $$;

-- Indexes on the parent table (inherited by all partitions)
CREATE INDEX IF NOT EXISTS idx_metrics_svc_ts   ON metrics (service_id, timestamp DESC);
CREATE INDEX IF NOT EXISTS idx_metrics_name_ts  ON metrics (metric_name, timestamp DESC);

-- ── anomalies ─────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS anomalies (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    service_id    VARCHAR(36)  NOT NULL,
    metric_name   VARCHAR(100) NOT NULL,
    anomaly_score DOUBLE PRECISION NOT NULL,
    severity      VARCHAR(20)  NOT NULL CHECK (severity IN ('low','medium','high','critical')),
    model_used    VARCHAR(100) NOT NULL DEFAULT 'ensemble',
    expected_value DOUBLE PRECISION,
    actual_value  DOUBLE PRECISION NOT NULL,
    description   TEXT,
    root_cause    TEXT,
    resolved      BOOLEAN      NOT NULL DEFAULT FALSE,
    detected_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    resolved_at   TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_anomalies_svc     ON anomalies (service_id, detected_at DESC);
CREATE INDEX IF NOT EXISTS idx_anomalies_open    ON anomalies (resolved, detected_at DESC) WHERE resolved = FALSE;
CREATE INDEX IF NOT EXISTS idx_anomalies_sev     ON anomalies (severity, detected_at DESC);

-- ── alerts ────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS alerts (
    id                UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    service_id        VARCHAR(36) NOT NULL,
    service_name      VARCHAR(255),
    metric_name       VARCHAR(100) NOT NULL,
    severity          VARCHAR(20) NOT NULL,
    anomaly_score     DOUBLE PRECISION,
    message           TEXT,
    channels_notified VARCHAR(100),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_alerts_svc  ON alerts (service_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_alerts_ts   ON alerts (created_at DESC);

-- ── metric_baselines ──────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS metric_baselines (
    service_id   VARCHAR(36)  NOT NULL,
    metric_name  VARCHAR(100) NOT NULL,
    mean_value   DOUBLE PRECISION,
    std_value    DOUBLE PRECISION,
    p50_value    DOUBLE PRECISION,
    p95_value    DOUBLE PRECISION,
    p99_value    DOUBLE PRECISION,
    sample_count BIGINT DEFAULT 0,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (service_id, metric_name)
);

-- ── Useful views ──────────────────────────────────────────────────
CREATE OR REPLACE VIEW v_active_anomalies AS
    SELECT a.*, s.name AS service_name
    FROM   anomalies a
    JOIN   services  s ON s.id = a.service_id
    WHERE  a.resolved = FALSE
    ORDER  BY a.detected_at DESC;

CREATE OR REPLACE VIEW v_service_health AS
    SELECT
        s.id,
        s.name,
        s.environment,
        s.last_seen,
        CASE
            WHEN s.last_seen < NOW() - INTERVAL '2 minutes' THEN 'unknown'
            WHEN s.last_seen < NOW() - INTERVAL '30 seconds' THEN 'degraded'
            ELSE 'healthy'
        END AS status,
        COUNT(a.id) FILTER (WHERE a.resolved = FALSE) AS active_anomalies
    FROM  services s
    LEFT  JOIN anomalies a ON a.service_id = s.id
    GROUP BY s.id, s.name, s.environment, s.last_seen;

-- ── Partition maintenance function ────────────────────────────────
CREATE OR REPLACE FUNCTION drop_old_metric_partitions(retain_days INTEGER DEFAULT 7)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    r RECORD;
BEGIN
    FOR r IN
        SELECT inhrelid::regclass AS ptable
        FROM   pg_inherits
        JOIN   pg_class ON pg_class.oid = inhrelid
        WHERE  inhparent = 'metrics'::regclass
    LOOP
        IF r.ptable::text < 'metrics_' || TO_CHAR(CURRENT_DATE - retain_days, 'YYYY_MM_DD') THEN
            EXECUTE 'DROP TABLE IF EXISTS ' || r.ptable;
            RAISE NOTICE 'Dropped old partition: %', r.ptable;
        END IF;
    END LOOP;
END $$;

-- Run like:  SELECT drop_old_metric_partitions(7);
