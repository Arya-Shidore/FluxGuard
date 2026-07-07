# FluxGuard ⚡ Distributed Rate Limiter

> **Spring Boot + Redis (Token Bucket + Sliding Window) | Docker | Kubernetes | Prometheus | Grafana**

A production-grade distributed API rate limiter enforcing configurable per-user quotas across horizontally scaled nodes with **sub-2ms overhead** and **zero counter drift**.

---

## Architecture

```
Client Requests
      │
 ┌────▼──────────────────────────┐
 │   NGINX Load Balancer         │
 │   (Round-robin → 3 replicas)  │
 └────┬──────────────────────────┘
      │
 ┌────▼──────────────────────────┐
 │  Spring Boot App (×3 pods)    │
 │  @RateLimit AOP Aspect        │──→ HTTP 429 + Retry-After
 │  Micrometer metrics           │
 └────┬──────────────────────────┘
      │ atomic EVAL (Lua script)
 ┌────▼──────────────────────────┐
 │        Redis                  │
 │  Token Bucket → HMSET         │
 │  Sliding Window → ZSET        │
 └─────────────────┬─────────────┘
                   │ scrape
 ┌─────────────────▼─────────────┐
 │        Prometheus             │
 └─────────────────┬─────────────┘
                   │ datasource
 ┌─────────────────▼─────────────┐
 │        Grafana                │
 │  Throughput / Rejections /    │
 │  p50/p95/p99 Latencies        │
 └───────────────────────────────┘
```

---

## Key Features

| Feature | Detail |
|---------|--------|
| **Token Bucket** | Burst-friendly; configurable capacity + refill rate |
| **Sliding Window** | No boundary spikes; precise per-window counting via ZSET |
| **Atomic Lua Scripts** | All Redis ops in a single `EVAL` — zero race conditions |
| **`@RateLimit` annotation** | Declarative per-endpoint config (algorithm, capacity, key strategy) |
| **Key Strategies** | `USER_ID` (X-User-Id), `IP_ADDRESS` (X-Forwarded-For), `API_KEY` (X-Api-Key) |
| **HTTP 429** | RFC 6585 compliant with `Retry-After` + `X-RateLimit-*` headers |
| **Prometheus metrics** | 5 custom meters: throughput, rejections, Redis latency, aspect overhead |
| **Grafana dashboard** | Pre-provisioned — throughput, rejection rates, p50/p95/p99 latencies |
| **Docker Compose** | Full local stack: 3 app replicas + NGINX + Redis + Prometheus + Grafana |
| **Kubernetes** | StatefulSet Redis, Deployment ×3, HPA (3→10 pods), Prometheus K8s SD |

---

## Quick Start — Docker Compose

### Prerequisites
- Docker Desktop
- Maven 3.9+ (or use `./mvnw`)

```bash
# 1. Build the JAR
mvn package -DskipTests

# 2. Start the full stack
docker-compose up --build -d

# 3. Test the demo endpoint (token bucket — 20 burst / 10 req/s per user)
curl -H "X-User-Id: alice" http://localhost:8080/api/v1/demo

# 4. Trigger a 429 (5 req/10s sliding window)
for i in $(seq 1 8); do
  curl -s -o /dev/null -w "%{http_code}\n" http://localhost:8080/api/v1/public
done

# 5. Open Grafana at http://localhost:3000 (admin / fluxguard)
```

### Services

| Service | URL |
|---------|-----|
| FluxGuard API (via NGINX LB) | http://localhost:8080 |
| App Replica 1 (direct) | http://localhost:8081 |
| App Replica 2 (direct) | http://localhost:8082 |
| App Replica 3 (direct) | http://localhost:8083 |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| Prometheus | http://localhost:9090 |
| Grafana | http://localhost:3000 |

---

## API Endpoints

### Demo Endpoints

| Method | Path | Algorithm | Key | Limit |
|--------|------|-----------|-----|-------|
| `GET` | `/api/v1/demo` | Token Bucket | X-User-Id | 20 burst / 10/s |
| `GET` | `/api/v1/search?q=` | Sliding Window | IP | 30 req / 60s |
| `GET` | `/api/v1/premium` | Token Bucket | X-Api-Key | 200 burst / 50/s |
| `GET` | `/api/v1/public` | Sliding Window | IP | 5 req / 10s |
| `POST` | `/api/v1/data` | Token Bucket | X-User-Id | 5 burst / 2/s |

### Admin Endpoints

| Method | Path | Description |
|--------|------|-------------|
| `GET` | `/admin/rate-limits` | List all active Redis keys |
| `GET` | `/admin/rate-limits/user/{userId}` | Inspect state for one user |
| `DELETE` | `/admin/rate-limits/user/{userId}` | Reset limits for one user |
| `DELETE` | `/admin/rate-limits/all` | Flush all rate-limit keys |
| `GET` | `/admin/info` | System info |

### Rate Limit Response Headers

```
HTTP 429 Too Many Requests
Retry-After: 5
X-RateLimit-Remaining: 0
X-RateLimit-Algorithm: TOKEN_BUCKET
```

---

## Adding `@RateLimit` to Your Own Endpoints

```java
@RateLimit(
    algorithm   = Algorithm.TOKEN_BUCKET,
    capacity    = 100,          // burst ceiling
    refillRate  = 10,           // tokens added per second
    keyStrategy = KeyStrategy.USER_ID,
    keyPrefix   = "my-endpoint" // optional custom Redis key prefix
)
@GetMapping("/my-endpoint")
public ResponseEntity<?> myEndpoint() { ... }

// Or with Sliding Window:
@RateLimit(
    algorithm   = Algorithm.SLIDING_WINDOW,
    limit       = 50,           // max requests in window
    window      = 60,           // window size in seconds
    keyStrategy = KeyStrategy.IP_ADDRESS
)
@GetMapping("/search")
public ResponseEntity<?> search() { ... }
```

---

## Algorithms

### Token Bucket (`token_bucket.lua`)
- State: Redis Hash `{tokens, timestamp}`
- Refills at `refillRate` tokens/second (calculated from elapsed time on each request)
- Supports burst traffic up to `capacity`
- Returns: `{allowed, remaining, retry_after_ms}`

### Sliding Window (`sliding_window.lua`)
- State: Redis Sorted Set (score = timestamp ms)
- Removes stale entries with `ZREMRANGEBYSCORE` on every request
- No boundary spikes vs. fixed window counters
- Returns: `{allowed, remaining, retry_after_ms}`

Both scripts execute as a single atomic Redis `EVAL` — no multi-command sequences that could race.

---

## Prometheus Metrics

| Metric | Type | Labels |
|--------|------|--------|
| `fluxguard_requests_total` | Counter | `endpoint`, `algorithm`, `status` |
| `fluxguard_rate_limit_exceeded_total` | Counter | `endpoint`, `algorithm` |
| `fluxguard_redis_latency_seconds` | Timer | `algorithm` |
| `fluxguard_aspect_latency_seconds` | Timer | `endpoint` |
| `fluxguard_tokens_remaining_total` | Counter | `algorithm` |

View raw metrics: `http://localhost:8081/actuator/prometheus`

### Example PromQL

```promql
# Request throughput
sum(rate(fluxguard_requests_total[1m])) by (endpoint)

# Rejection rate
sum(rate(fluxguard_rate_limit_exceeded_total[1m]))

# p99 Redis Lua latency (ms)
histogram_quantile(0.99, sum(rate(fluxguard_redis_latency_seconds_bucket[1m])) by (le)) * 1000

# p99 HTTP request latency (ms)
histogram_quantile(0.99, sum(rate(http_server_requests_seconds_bucket[1m])) by (le)) * 1000
```

---

## Kubernetes Deployment

```bash
# Build and load image into cluster (minikube example)
mvn package -DskipTests
docker build -t fluxguard:1.0.0 .
minikube image load fluxguard:1.0.0

# Apply all manifests
kubectl apply -f k8s/namespace.yaml
kubectl apply -f k8s/redis/
kubectl apply -f k8s/app/
kubectl apply -f k8s/monitoring/

# Verify
kubectl get pods -n fluxguard
kubectl get hpa -n fluxguard

# Port-forward to test
kubectl port-forward -n fluxguard svc/fluxguard 8080:80
```

### HPA
- Min: 3 pods | Max: 10 pods
- Scale up at 70% CPU or 80% memory
- Scale-up window: 30s (+2 pods max)
- Scale-down window: 120s (-1 pod max)

---

## Load Testing

```bash
# Install Apache Bench
brew install httpd  # or apt install apache2-utils

# Hammer the token bucket endpoint (1000 requests, 50 concurrent)
ab -n 1000 -c 50 \
   -H "X-User-Id: load-test-user" \
   http://localhost:8080/api/v1/demo

# Watch the Grafana dashboard for 429s spiking
# Expected: ~20 allowed immediately (burst), then ~10/s refill
```

---

## Running Tests

```bash
# Unit tests (no Docker required)
mvn test -Dtest=RateLimiterServiceTest

# Integration tests (requires Docker for Testcontainers)
mvn test -Dtest=RateLimiterIntegrationTest

# All tests
mvn test
```

---

## Project Structure

```
FluxGuard/
├── src/main/java/com/fluxguard/
│   ├── annotation/       # @RateLimit, Algorithm, KeyStrategy
│   ├── aspect/           # AOP interceptor
│   ├── config/           # Redis, Metrics config
│   ├── controller/       # DemoApiController, AdminController
│   ├── dto/              # RateLimitResult, RateLimitConfig, ApiResponse
│   ├── exception/        # RateLimitExceededException, GlobalExceptionHandler
│   └── service/          # RateLimiterService, MetricsService
├── src/main/resources/lua/
│   ├── token_bucket.lua  # Atomic token bucket Lua script
│   └── sliding_window.lua # Atomic sliding window Lua script
├── docker/
│   ├── nginx/nginx.conf
│   ├── prometheus/prometheus.yml
│   └── grafana/provisioning/
├── k8s/
│   ├── namespace.yaml
│   ├── redis/
│   ├── app/              # Deployment, Service, ConfigMap, HPA
│   └── monitoring/       # Prometheus, Grafana
├── docker-compose.yml
├── Dockerfile
└── pom.xml
```
