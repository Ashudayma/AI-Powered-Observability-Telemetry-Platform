"""
root_cause_analyzer.py
Causal chain analyzer for anomaly root cause analysis (RCA).

Uses a hand-crafted causal knowledge graph:
  anomalous metric → likely causative metrics with human-readable descriptions.

This is domain knowledge encoded as code. Real production systems
(Datadog, Dynatrace) build these graphs from historical incident data.
Our version covers the most common microservice causal chains.
"""

# Causal knowledge graph
# key = metric showing anomaly
# value = list of (metric_to_check, description_if_correlated)
CAUSAL_CHAINS: dict[str, list[tuple[str, str]]] = {
    "latency_p99": [
        ("cpu_usage",      "High CPU may be causing request queuing and increased latency"),
        ("db_connections", "DB connection pool exhaustion often causes latency spikes"),
        ("gc_pause_ms",    "Garbage collection pauses directly block request processing"),
        ("queue_depth",    "Growing queue suggests the service cannot keep up with demand"),
        ("memory_usage",   "High memory pressure may be triggering GC or paging"),
    ],
    "error_rate": [
        ("db_connections", "DB unavailability causes downstream errors"),
        ("memory_usage",   "Memory exhaustion leads to OOMKilled or panic errors"),
        ("cpu_usage",      "CPU saturation causes timeouts which manifest as errors"),
        ("latency_p99",    "Extreme latency often precedes or accompanies error spikes"),
        ("active_threads", "Thread pool exhaustion causes request rejection errors"),
    ],
    "cpu_usage": [
        ("request_rate",   "Sudden traffic spike increases CPU demand"),
        ("active_threads", "Excessive concurrency (thread storms) drives CPU up"),
        ("gc_pause_ms",    "Frequent GC cycles consume significant CPU"),
        ("queue_depth",    "Large backlog forces continuous processing, saturating CPU"),
    ],
    "memory_usage": [
        ("active_threads", "Each thread allocates a stack; thread explosion → memory pressure"),
        ("request_rate",   "Traffic spike creates more objects faster than GC can collect"),
        ("gc_pause_ms",    "Correlation confirms GC is struggling with the memory load"),
        ("db_connections", "Connection objects and result sets consume significant heap"),
    ],
    "db_connections": [
        ("request_rate",   "Traffic surge exhausts the connection pool"),
        ("latency_p99",    "Slow queries hold connections open longer"),
        ("active_threads", "More concurrent threads → more simultaneous DB calls"),
    ],
    "request_rate": [
        ("cpu_usage",      "Traffic surge is consuming CPU"),
        ("latency_p99",    "High load is increasing response times"),
        ("error_rate",     "Overload is causing downstream failures"),
    ],
    "gc_pause_ms": [
        ("memory_usage",   "High heap occupancy forces frequent GC cycles"),
        ("latency_p99",    "GC pauses directly cause latency spikes (stop-the-world)"),
        ("active_threads", "More concurrent allocations accelerate heap exhaustion"),
    ],
    "disk_usage": [
        ("network_out",    "High outbound traffic may indicate disk-heavy logging"),
        ("request_rate",   "High traffic generates more log writes"),
    ],
}


class RootCauseAnalyzer:
    """
    Analyzes the root cause of an anomalous metric.
    In a real system, this would also query other metrics for correlation.
    Here we return the causal chain description based on domain knowledge.
    """

    def analyze(self, service_id: str, metric_name: str,
                window: list[float], score: float) -> str:
        """
        Return a human-readable root cause analysis string.
        """
        causes = CAUSAL_CHAINS.get(metric_name, [])
        if not causes:
            return (
                f"No predefined causal chain for '{metric_name}'. "
                f"Investigate correlated metrics and recent deployments."
            )

        lines = [f"Anomaly detected in '{metric_name}' (score={score:.3f}). Possible causes:"]
        for i, (related_metric, description) in enumerate(causes[:4], 1):
            lines.append(f"  {i}. Check '{related_metric}': {description}.")

        lines.append("")
        lines.append("Recommended actions:")
        lines.extend(self._recommendations(metric_name))

        return "\n".join(lines)

    def _recommendations(self, metric: str) -> list[str]:
        recs = {
            "latency_p99": [
                "  → Check DB slow query log for queries > 1s",
                "  → Review thread pool configuration and active thread count",
                "  → Look for recent deployments that changed request handling",
            ],
            "error_rate": [
                "  → Check application logs for exception stack traces",
                "  → Verify downstream dependencies (DB, cache, external APIs) are healthy",
                "  → Review error breakdown by type (5xx vs timeout vs connection refused)",
            ],
            "cpu_usage": [
                "  → Profile application for hot loops or N+1 queries",
                "  → Check if autoscaling triggered; if not, scale manually",
                "  → Verify no runaway cron jobs or background tasks",
            ],
            "memory_usage": [
                "  → Capture heap dump for memory leak analysis",
                "  → Review JVM GC logs for promotion failure or old gen saturation",
                "  → Check for unbounded caches or connection pools",
            ],
        }
        return recs.get(metric, ["  → Review application logs and recent deployments"])
