import React, { useState, useEffect, useRef, useCallback } from 'react';
import {
  AreaChart, Area, LineChart, Line,
  XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer
} from 'recharts';

// ── Config ────────────────────────────────────────────────────────
const WS_URL  = process.env.REACT_APP_WS_URL  || 'ws://localhost:8000';
const API_URL = process.env.REACT_APP_API_URL || 'http://localhost:8000';

// ── Color helpers ─────────────────────────────────────────────────
const SEVERITY_COLOR = { critical: '#ef4444', high: '#f97316', medium: '#eab308', low: '#22c55e' };
const STATUS_COLOR   = { healthy: '#22c55e', degraded: '#eab308', unknown: '#6b7280' };
const METRIC_COLORS  = ['#60a5fa','#34d399','#a78bfa','#f472b6','#fb923c','#facc15'];

const fmt = n => (typeof n === 'number' ? n.toFixed(2) : 'N/A');
const timeLabel = ts => new Date(ts).toLocaleTimeString('en', { hour12: false, hour: '2-digit', minute: '2-digit', second: '2-digit' });

// ── Styles ────────────────────────────────────────────────────────
const styles = `
  *, *::before, *::after { box-sizing: border-box; margin: 0; padding: 0; }
  html, body, #root { height: 100%; }
  body {
    background: #050d1a;
    color: #e2e8f0;
    font-family: 'Inter', sans-serif;
    font-size: 14px;
    overflow-x: hidden;
  }
  ::-webkit-scrollbar { width: 6px; }
  ::-webkit-scrollbar-track { background: #0d1b2e; }
  ::-webkit-scrollbar-thumb { background: #1e3a5f; border-radius: 3px; }
`;

// ── Sub-components ────────────────────────────────────────────────
function StatCard({ label, value, color = '#60a5fa', sub }) {
  return (
    <div style={{
      background: '#0d1b2e', border: `1px solid ${color}33`,
      borderRadius: 10, padding: '18px 22px', flex: 1, minWidth: 140,
      borderLeft: `4px solid ${color}`,
    }}>
      <div style={{ color: '#94a3b8', fontSize: 12, textTransform: 'uppercase', letterSpacing: 1 }}>{label}</div>
      <div style={{ fontSize: 32, fontWeight: 700, color, fontFamily: "'JetBrains Mono', monospace", marginTop: 6 }}>{value}</div>
      {sub && <div style={{ color: '#64748b', fontSize: 11, marginTop: 4 }}>{sub}</div>}
    </div>
  );
}

function ServiceBadge({ service }) {
  const color = STATUS_COLOR[service.status] || '#6b7280';
  return (
    <div style={{
      background: '#0d1b2e', border: '1px solid #1e3a5f', borderRadius: 8,
      padding: '12px 16px', display: 'flex', justifyContent: 'space-between', alignItems: 'center',
    }}>
      <div>
        <div style={{ fontWeight: 600, color: '#e2e8f0' }}>{service.name}</div>
        <div style={{ color: '#64748b', fontSize: 12, marginTop: 2 }}>
          {service.host} · {service.environment}
        </div>
      </div>
      <div style={{
        background: color + '20', color, border: `1px solid ${color}40`,
        borderRadius: 20, padding: '3px 12px', fontSize: 12, fontWeight: 600,
      }}>{service.status}</div>
    </div>
  );
}

function AnomalyRow({ anomaly, onResolve }) {
  const color = SEVERITY_COLOR[anomaly.severity] || '#6b7280';
  return (
    <div style={{
      background: '#0d1b2e', border: `1px solid ${color}33`,
      borderRadius: 8, padding: '12px 16px', marginBottom: 8,
      borderLeft: `3px solid ${color}`,
    }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start' }}>
        <div style={{ flex: 1 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 4 }}>
            <span style={{ color, fontWeight: 700, textTransform: 'uppercase', fontSize: 11 }}>
              {anomaly.severity}
            </span>
            <span style={{ color: '#94a3b8', fontFamily: "'JetBrains Mono', monospace", fontSize: 12 }}>
              {anomaly.metric_name}
            </span>
            <span style={{ color: '#64748b', fontSize: 11 }}>
              score: {fmt(anomaly.anomaly_score)}
            </span>
          </div>
          <div style={{ color: '#cbd5e1', fontSize: 12 }}>
            value: <strong style={{ fontFamily: "'JetBrains Mono', monospace" }}>{fmt(anomaly.actual_value)}</strong>
            {anomaly.expected_value != null && (
              <> · expected: <strong style={{ fontFamily: "'JetBrains Mono', monospace" }}>{fmt(anomaly.expected_value)}</strong></>
            )}
          </div>
          {anomaly.root_cause && (
            <div style={{ color: '#94a3b8', fontSize: 11, marginTop: 6, maxWidth: 500, lineHeight: 1.5 }}>
              {anomaly.root_cause.split('\n').slice(0, 2).join(' ')}
            </div>
          )}
        </div>
        <button
          onClick={() => onResolve(anomaly.id)}
          style={{
            background: 'transparent', border: `1px solid ${color}60`, color,
            borderRadius: 6, padding: '4px 12px', cursor: 'pointer', fontSize: 12,
            transition: 'all 0.2s',
          }}
          onMouseOver={e => e.target.style.background = color + '20'}
          onMouseOut={e => e.target.style.background = 'transparent'}
        >
          Resolve
        </button>
      </div>
    </div>
  );
}

function MetricChart({ metricName, data, color }) {
  if (!data || data.length === 0) return null;
  const latest = data[data.length - 1]?.value;
  return (
    <div style={{
      background: '#0d1b2e', border: '1px solid #1e3a5f',
      borderRadius: 10, padding: '14px 16px',
    }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 }}>
        <span style={{ color: '#94a3b8', fontSize: 12, textTransform: 'uppercase', letterSpacing: 1 }}>
          {metricName.replace(/_/g, ' ')}
        </span>
        <span style={{ color, fontFamily: "'JetBrains Mono', monospace", fontWeight: 700 }}>
          {fmt(latest)}
        </span>
      </div>
      <ResponsiveContainer width="100%" height={80}>
        <AreaChart data={data} margin={{ top: 2, right: 0, left: 0, bottom: 2 }}>
          <defs>
            <linearGradient id={`grad-${metricName}`} x1="0" y1="0" x2="0" y2="1">
              <stop offset="5%"  stopColor={color} stopOpacity={0.3} />
              <stop offset="95%" stopColor={color} stopOpacity={0}   />
            </linearGradient>
          </defs>
          <CartesianGrid strokeDasharray="3 3" stroke="#1e3a5f" />
          <YAxis domain={['auto','auto']} hide />
          <XAxis dataKey="ts" hide />
          <Tooltip
            contentStyle={{ background: '#0d1b2e', border: `1px solid ${color}`, borderRadius: 6, fontSize: 12 }}
            formatter={v => [fmt(v), metricName]}
            labelFormatter={() => ''}
          />
          <Area type="monotone" dataKey="value" stroke={color} fill={`url(#grad-${metricName})`} strokeWidth={2} dot={false} />
        </AreaChart>
      </ResponsiveContainer>
    </div>
  );
}

// ── Main App ──────────────────────────────────────────────────────
export default function App() {
  const [connected, setConnected]     = useState(false);
  const [services,  setServices]      = useState([]);
  const [anomalies, setAnomalies]     = useState([]);
  const [stats,     setStats]         = useState({});
  const [metricHistory, setMetricHistory] = useState({});   // {metric_name: [{ts, value}]}
  const [activeTab, setActiveTab]     = useState('dashboard');
  const wsRef = useRef(null);
  const reconnectRef = useRef(null);

  // ── WebSocket connection ────────────────────────────────────
  const connect = useCallback(() => {
    if (wsRef.current?.readyState === WebSocket.OPEN) return;
    const ws = new WebSocket(`${WS_URL}/ws/dashboard`);

    ws.onopen  = () => { setConnected(true); clearTimeout(reconnectRef.current); };
    ws.onclose = () => {
      setConnected(false);
      reconnectRef.current = setTimeout(connect, 3000);
    };
    ws.onerror = () => ws.close();

    ws.onmessage = (event) => {
      try {
        const data = JSON.parse(event.data);
        if (data.type !== 'snapshot') return;

        setServices(data.services  || []);
        setAnomalies(data.active_anomalies || []);
        setStats(data.stats || {});

        // Update metric history (rolling 60-point windows per metric)
        const ts = new Date(data.timestamp).getTime();
        setMetricHistory(prev => {
          const next = { ...prev };
          (data.services || []).forEach(svc => {
            if (svc.latest_metrics) {
              Object.entries(svc.latest_metrics).forEach(([name, meta]) => {
                const val = typeof meta === 'object' ? meta.value : meta;
                if (val === undefined) return;
                const key = `${svc.id}-${name}`;
                const prev_pts = next[key] || [];
                next[key] = [...prev_pts.slice(-59), { ts, value: Number(val) }];
              });
            }
          });
          return next;
        });
      } catch (e) {
        console.error('WS parse error', e);
      }
    };

    wsRef.current = ws;
  }, []);

  useEffect(() => {
    connect();
    return () => {
      clearTimeout(reconnectRef.current);
      wsRef.current?.close();
    };
  }, [connect]);

  // ── Demo data injection (shown if no real data yet) ─────────
  useEffect(() => {
    if (services.length === 0 && stats.total_services === undefined) {
      // Inject fake data so the dashboard isn't blank on first load
      const fakeServices = [
        { id: 'svc-1', name: 'api-gateway',      host: 'host-1', environment: 'production', status: 'healthy' },
        { id: 'svc-2', name: 'order-service',     host: 'host-2', environment: 'production', status: 'healthy' },
        { id: 'svc-3', name: 'payment-service',   host: 'host-3', environment: 'production', status: 'degraded' },
        { id: 'svc-4', name: 'inventory-service', host: 'host-4', environment: 'staging',    status: 'healthy' },
      ];
      setServices(fakeServices);
      setStats({ total_services: 4, active_anomalies: 1, critical_anomalies: 0, high_anomalies: 1 });
      setAnomalies([{
        id: 'demo-1', service_id: 'svc-3', metric_name: 'latency_p99',
        anomaly_score: 0.82, severity: 'high',
        actual_value: 847.3, expected_value: 120.5,
        description: 'Latency spike on payment-service',
        root_cause: 'Check DB connections: DB connection pool exhaustion often causes latency spikes.',
        model_used: 'isolation_forest+lstm_autoencoder',
      }]);
    }
  }, [services.length, stats.total_services]);

  // ── Demo metric sparklines ────────────────────────────────────
  const demoMetrics = useRef({});
  useEffect(() => {
    const interval = setInterval(() => {
      if (!connected || Object.keys(metricHistory).length === 0) {
        // Generate demo sparkline data
        demoMetrics.current = {};
        const now = Date.now();
        ['cpu_usage','memory_usage','error_rate','latency_p99'].forEach((name, i) => {
          const base = [40, 55, 1, 120][i];
          const noise = [20, 15, 1, 60][i];
          demoMetrics.current[name] = Array.from({length: 30}, (_, j) => ({
            ts: now - (30-j)*1000,
            value: base + Math.random() * noise,
          }));
        });
      }
    }, 1000);
    return () => clearInterval(interval);
  }, [connected, metricHistory]);

  // ── Resolve handler ──────────────────────────────────────────
  const resolveAnomaly = async (id) => {
    try {
      await fetch(`${API_URL}/api/v1/anomalies/${id}/resolve`, { method: 'PATCH' });
      setAnomalies(prev => prev.filter(a => a.id !== id));
    } catch {
      setAnomalies(prev => prev.filter(a => a.id !== id));
    }
  };

  // ── Render ────────────────────────────────────────────────────
  const allMetricData = Object.keys(metricHistory).length > 0
      ? metricHistory
      : Object.fromEntries(Object.entries(demoMetrics.current).map(([k,v]) => [`demo-${k}`, v]));

  return (
    <>
      <style>{styles}</style>
      <div style={{ minHeight: '100vh', display: 'flex', flexDirection: 'column' }}>

        {/* Header */}
        <header style={{
          background: '#070f1f', borderBottom: '1px solid #1e3a5f',
          padding: '14px 28px', display: 'flex', alignItems: 'center',
          justifyContent: 'space-between', position: 'sticky', top: 0, zIndex: 100,
        }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
            <div style={{
              width: 10, height: 10, borderRadius: '50%',
              background: connected ? '#22c55e' : '#ef4444',
              boxShadow: connected ? '0 0 8px #22c55e' : 'none',
            }} />
            <span style={{ fontFamily: "'JetBrains Mono', monospace", fontWeight: 700, fontSize: 16, color: '#60a5fa' }}>
              AI Observability Platform
            </span>
          </div>
          <div style={{ display: 'flex', gap: 20, alignItems: 'center' }}>
            {['dashboard','services','anomalies'].map(tab => (
              <button key={tab} onClick={() => setActiveTab(tab)} style={{
                background: activeTab === tab ? '#1e3a5f' : 'transparent',
                color: activeTab === tab ? '#60a5fa' : '#94a3b8',
                border: 'none', padding: '6px 16px', borderRadius: 6, cursor: 'pointer',
                textTransform: 'capitalize', fontWeight: activeTab === tab ? 600 : 400,
              }}>{tab}</button>
            ))}
            <span style={{ color: '#334155', fontSize: 12 }}>
              {connected ? '● Live' : '○ Connecting...'}
            </span>
          </div>
        </header>

        {/* Main content */}
        <main style={{ flex: 1, padding: '24px 28px' }}>

          {/* ── Dashboard Tab ─────────────────────────────── */}
          {activeTab === 'dashboard' && (<>

            {/* Stat cards */}
            <div style={{ display: 'flex', gap: 16, marginBottom: 28, flexWrap: 'wrap' }}>
              <StatCard label="Total Services"    value={stats.total_services    ?? services.length} color="#60a5fa" />
              <StatCard label="Active Anomalies"  value={stats.active_anomalies  ?? anomalies.length} color="#f97316"  sub="unresolved" />
              <StatCard label="Critical"          value={stats.critical_anomalies ?? 0} color="#ef4444" />
              <StatCard label="High"              value={stats.high_anomalies    ?? 0} color="#f97316" />
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 20, marginBottom: 28 }}>

              {/* Metric charts */}
              <div>
                <h2 style={{ color: '#94a3b8', fontSize: 13, textTransform: 'uppercase', letterSpacing: 1, marginBottom: 14 }}>
                  Live Metrics
                </h2>
                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 12 }}>
                  {Object.entries(allMetricData).slice(0, 8).map(([key, data], i) => {
                    const name = key.replace(/^[^-]+-/, '').replace(/-/g, '_');
                    return <MetricChart key={key} metricName={name} data={data} color={METRIC_COLORS[i % METRIC_COLORS.length]} />;
                  })}
                  {Object.keys(allMetricData).length === 0 && (
                    <div style={{ gridColumn: '1/-1', color: '#334155', textAlign: 'center', padding: 40 }}>
                      Waiting for metric data…<br/>
                      <span style={{ fontSize: 12 }}>Start test_sender.py to stream metrics</span>
                    </div>
                  )}
                </div>
              </div>

              {/* Anomaly feed */}
              <div>
                <h2 style={{ color: '#94a3b8', fontSize: 13, textTransform: 'uppercase', letterSpacing: 1, marginBottom: 14 }}>
                  Anomaly Feed ({anomalies.length})
                </h2>
                <div style={{ maxHeight: 500, overflowY: 'auto' }}>
                  {anomalies.length === 0 ? (
                    <div style={{ color: '#22c55e', textAlign: 'center', padding: 40 }}>
                      ✓ No active anomalies
                    </div>
                  ) : (
                    anomalies.map(a => (
                      <AnomalyRow key={a.id} anomaly={a} onResolve={resolveAnomaly} />
                    ))
                  )}
                </div>
              </div>
            </div>
          </>)}

          {/* ── Services Tab ──────────────────────────────── */}
          {activeTab === 'services' && (<>
            <h2 style={{ color: '#e2e8f0', fontSize: 20, fontWeight: 600, marginBottom: 20 }}>
              Services ({services.length})
            </h2>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(320px, 1fr))', gap: 12 }}>
              {services.map(s => <ServiceBadge key={s.id} service={s} />)}
              {services.length === 0 && (
                <div style={{ color: '#334155', padding: 40 }}>No services registered yet.</div>
              )}
            </div>
          </>)}

          {/* ── Anomalies Tab ─────────────────────────────── */}
          {activeTab === 'anomalies' && (<>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 20 }}>
              <h2 style={{ color: '#e2e8f0', fontSize: 20, fontWeight: 600 }}>
                Active Anomalies ({anomalies.length})
              </h2>
            </div>
            {anomalies.length === 0 ? (
              <div style={{ color: '#22c55e', textAlign: 'center', padding: 60, fontSize: 16 }}>
                ✓ All clear — no active anomalies
              </div>
            ) : (
              anomalies.map(a => (
                <AnomalyRow key={a.id} anomaly={a} onResolve={resolveAnomaly} />
              ))
            )}
          </>)}
        </main>
      </div>
    </>
  );
}
