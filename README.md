# Rate Limiter Spring Boot Starter

> [Versão em Português](#português) | [English Version](#english)

---

<a id="português"></a>
## Português

Projeto Maven multi-módulo em Java 21 + Spring Boot 3.5 composto por um **starter reutilizável** (`rate-limiter-starter`) com autoconfiguração de **Token Bucket** em memória e uma **aplicação de exemplo** (`rate-limiter-demo`).

### Módulos

- **`rate-limiter-starter`**: algoritmo `TokenBucketRateLimiter` com `Clock` injetável, filtro servlet `RateLimitFilter` (isolado em configuração condicional para não quebrar apps sem Spring Web), `RateLimitKeyResolver` plugável e autoconfiguração via `AutoConfiguration.imports`.
- **`rate-limiter-demo`**: aplicação Spring Boot que importa o starter e expõe `/api/v1/echo` (limitado) e `/health` (excluído do limite).

### O que o código implementa

- **Token Bucket configurável**: propriedades `rate-limiter.capacity`, `rate-limiter.refill-tokens`, `rate-limiter.refill-period` (máx. 365 dias), `rate-limiter.idle-ttl` (exigido `>= refill-period`), `rate-limiter.max-keys`, `rate-limiter.key-strategy` (`IP` ou `HEADER`), `rate-limiter.key-header` e `rate-limiter.exclude-paths` (considerando `server.servlet.context-path`).
- **Relógio injetável (`java.time.Clock`)**: testes avançam o tempo de forma determinística, sem `Thread.sleep`.
- **Respostas HTTP padronizadas**:
  - Requisições permitidas recebem `X-RateLimit-Limit` e `X-RateLimit-Remaining`.
  - Requisições bloqueadas recebem `429 Too Many Requests`, cabeçalho `Retry-After` (em segundos) e corpo RFC 7807 (`application/problem+json`).
- **Limite por IP por padrão (`key-strategy=IP`)**: usa `request.getRemoteAddr()`, impedindo que clientes burlem o limite inventando cabeçalhos `X-API-Key` ou `X-Forwarded-For`. A estratégia `key-strategy=HEADER` é opt-in e **só deve ser ativada quando um gateway ou filtro de autenticação anterior validar o cabeçalho**.
- **Expiração de chaves ociosas + memória limitada (fail-closed)**: chaves só ficam elegíveis para remoção quando estão ociosas há pelo menos `idle-ttl` **e** o balde já recarregou até `capacity`, impedindo que a inatividade devolva cota antes da hora. O teto `max-keys` é controlado atomicamente; quando cheio sem entradas elegíveis para remoção, chaves novas recebem `429` com `Retry-After` calculado até a próxima liberação real de vaga, mantendo chaves bloqueadas intactas.
- **Concorrência testada**: 50 threads simultâneas na mesma chave respeitam exatamente a capacidade configurada.

### Endpoints da aplicação de exemplo (`rate-limiter-demo`)

| Método | Caminho | Descrição |
|---|---|---|
| `GET` | `/api/v1/echo?message=hello` | Endpoint protegido pelo filtro (padrão no demo: 3 requisições / 30s por IP) |
| `GET` | `/health` | Endpoint excluído do rate limiter (`exclude-paths`) |

### Como rodar e testar

**Pré-requisitos:** Java 21. O Maven Wrapper está incluído na raiz.

**Linux / macOS:**
```bash
./mvnw -B clean verify
java -jar rate-limiter-demo/target/rate-limiter-demo-1.0.0.jar
```

**Windows (PowerShell 5.1+):**
```powershell
.\mvnw.cmd -B clean verify
java -jar rate-limiter-demo\target\rate-limiter-demo-1.0.0.jar
```

### Exemplos rápidos (Windows PowerShell 5.1+)

```powershell
# 1. Três chamadas permitidas para o IP local (capacity = 3)
1..3 | ForEach-Object {
  $r = Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:8080/api/v1/echo?message=ping$_"
  Write-Output "Call $_ -> HTTP $($r.StatusCode) Remaining=$($r.Headers['X-RateLimit-Remaining'])"
}

# 2. Quarta chamada -> 429 Too Many Requests com Retry-After
try {
  Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:8080/api/v1/echo?message=ping4" | Out-Null
} catch {
  $resp = $_.Exception.Response
  Write-Output "Call 4 -> HTTP $([int]$resp.StatusCode) Retry-After=$($resp.Headers['Retry-After'])"
}

# 3. /health é excluído do limite e continua respondendo 200
Invoke-RestMethod -Uri "http://localhost:8080/health"
```

### Exemplos rápidos (Linux / macOS `curl`)

```bash
for i in 1 2 3 4; do
  curl -i -s "http://localhost:8080/api/v1/echo?message=ping$i" | head -n 6
  echo "---"
done

curl -s http://localhost:8080/health
```

### Decisões técnicas e limitações

- **Estado local em memória (single-instance)**: adequado para instância única ou demonstração; em arquiteturas com múltiplas réplicas, cada instância mantém seu próprio contador (para limite global distribuído seria necessário um store compartilhado como Redis).
- **Comportamento fail-closed sob saturação (`max-keys`)**: se `max-keys` for atingido por chaves ativas não expiradas, chaves novas recebem `429` até que entradas ociosas expirem após `idle-ttl`.
- **Sem limpeza por thread em background**: a expiração de chaves ociosas ocorre sob demanda ao acessar a chave ou em varreduras espaçadas (no máximo 1×/s) quando `max-keys` é atingido (também exposta via `RateLimiter.evictExpired()`).
- **Sem suporte a Spring WebFlux**: o filtro incluído destina-se a aplicações Spring MVC (Servlet).
- **Resolução de IP sem `X-Forwarded-For`**: `DefaultRateLimitKeyResolver` usa `getRemoteAddr()` por padrão; aplicações atrás de proxy confiável devem configurar `ForwardedHeaderFilter` ou registrar um `RateLimitKeyResolver` próprio.

---

<a id="english"></a>
## English

Multi-module Maven project in Java 21 + Spring Boot 3.5 consisting of a **reusable starter** (`rate-limiter-starter`) with in-memory **Token Bucket** auto-configuration and a **demo application** (`rate-limiter-demo`).

### Modules

- **`rate-limiter-starter`**: `TokenBucketRateLimiter` with injectable `Clock`, servlet `RateLimitFilter` (isolated in a conditional web configuration so non-web apps start cleanly), pluggable `RateLimitKeyResolver`, and Spring Boot auto-configuration via `AutoConfiguration.imports`.
- **`rate-limiter-demo`**: Spring Boot application depending on the starter, exposing `/api/v1/echo` (rate-limited) and `/health` (excluded).

### What the code implements

- **Configurable Token Bucket**: properties `rate-limiter.capacity`, `rate-limiter.refill-tokens`, `rate-limiter.refill-period` (max 365 days), `rate-limiter.idle-ttl` (enforced `>= refill-period`), `rate-limiter.max-keys`, `rate-limiter.key-strategy` (`IP` or `HEADER`), `rate-limiter.key-header`, and `rate-limiter.exclude-paths` (aware of `server.servlet.context-path`).
- **Injectable clock (`java.time.Clock`)**: tests advance time deterministically without `Thread.sleep`.
- **Standardized HTTP responses**:
  - Allowed requests include `X-RateLimit-Limit` and `X-RateLimit-Remaining`.
  - Rejected requests return `429 Too Many Requests`, `Retry-After` (in seconds), and an RFC 7807 `ProblemDetail` (`application/problem+json`) body.
- **IP-based limiting by default (`key-strategy=IP`)**: uses `request.getRemoteAddr()`, preventing clients from bypassing limits with arbitrary `X-API-Key` or `X-Forwarded-For` headers. `key-strategy=HEADER` is opt-in and **must only be enabled when an upstream gateway or authentication filter validates the header**.
- **Idle key expiration & fail-closed bounded memory**: a key becomes eligible for eviction only after being idle for at least `idle-ttl` **and** refilling back to full `capacity`, so idleness never restores quota early. The `max-keys` cap is enforced atomically; when full with no evictable entries, unseen keys receive `429` with `Retry-After` calculated from the earliest upcoming eviction while keeping blocked keys intact.
- **Tested concurrency**: 50 concurrent threads hitting the same key respect the configured capacity exactly.

### Demo application endpoints (`rate-limiter-demo`)

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/v1/echo?message=hello` | Rate-limited endpoint (demo default: 3 requests / 30s per IP) |
| `GET` | `/health` | Excluded from rate limiting (`exclude-paths`) |

### How to run and test

**Prerequisites:** Java 21. Maven Wrapper is included at the repository root.

**Linux / macOS:**
```bash
./mvnw -B clean verify
java -jar rate-limiter-demo/target/rate-limiter-demo-1.0.0.jar
```

**Windows (PowerShell 5.1+):**
```powershell
.\mvnw.cmd -B clean verify
java -jar rate-limiter-demo\target\rate-limiter-demo-1.0.0.jar
```

### Quick examples (Windows PowerShell 5.1+)

```powershell
# 1. Three allowed requests from the local IP (capacity = 3)
1..3 | ForEach-Object {
  $r = Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:8080/api/v1/echo?message=ping$_"
  Write-Output "Call $_ -> HTTP $($r.StatusCode) Remaining=$($r.Headers['X-RateLimit-Remaining'])"
}

# 2. Fourth request -> 429 Too Many Requests with Retry-After
try {
  Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:8080/api/v1/echo?message=ping4" | Out-Null
} catch {
  $resp = $_.Exception.Response
  Write-Output "Call 4 -> HTTP $([int]$resp.StatusCode) Retry-After=$($resp.Headers['Retry-After'])"
}

# 3. /health is excluded from rate limiting and keeps returning 200
Invoke-RestMethod -Uri "http://localhost:8080/health"
```

### Quick examples (Linux / macOS `curl`)

```bash
for i in 1 2 3 4; do
  curl -i -s "http://localhost:8080/api/v1/echo?message=ping$i" | head -n 6
  echo "---"
done

curl -s http://localhost:8080/health
```

### Technical decisions and limitations

- **In-memory single-instance state**: suited for single-instance services or local demos; across multiple replicas each JVM keeps its own buckets (global rate limiting requires a shared store such as Redis).
- **Fail-closed under `max-keys` saturation**: if `max-keys` is full of non-expired keys, unseen keys receive `429` until idle entries expire after `idle-ttl`.
- **No background cleanup thread**: idle key expiration runs lazily on access or at most once per second when `max-keys` is reached (also available via `RateLimiter.evictExpired()`).
- **Servlet-only filter**: the built-in filter targets Spring MVC (Servlet) and does not include a reactive WebFlux filter.
- **No blind `X-Forwarded-For` trust**: `DefaultRateLimitKeyResolver` uses `getRemoteAddr()` by default; apps behind trusted proxies should enable `ForwardedHeaderFilter` or provide a custom `RateLimitKeyResolver` bean.
