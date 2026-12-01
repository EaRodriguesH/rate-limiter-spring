# Rate Limiter Spring Boot Starter

> [Versão em Português](#português) | [English Version](#english)

---

<a id="português"></a>
## Português

Projeto Maven multi-módulo em Java 21 + Spring Boot 3.5 composto por um **starter reutilizável** (`rate-limiter-starter`) com autoconfiguração de **Token Bucket** em memória e uma **aplicação de exemplo** (`rate-limiter-demo`).

### Módulos

- **`rate-limiter-starter`**: algoritmo `TokenBucketRateLimiter` com `Clock` injetável, filtro servlet `RateLimitFilter`, `RateLimitKeyResolver` plugável e autoconfiguração via `AutoConfiguration.imports`.
- **`rate-limiter-demo`**: aplicação Spring Boot que importa o starter e expõe `/api/v1/echo` (limitado) e `/health` (excluído do limite).

### O que o código implementa

- **Token Bucket configurável**: propriedades `rate-limiter.capacity`, `rate-limiter.refill-tokens`, `rate-limiter.refill-period`, `rate-limiter.idle-ttl`, `rate-limiter.max-keys`, `rate-limiter.key-header` e `rate-limiter.exclude-paths`.
- **Relógio injetável (`java.time.Clock`)**: testes avançam o tempo de forma determinística, sem `Thread.sleep`.
- **Respostas HTTP padronizadas**:
  - Requisições permitidas recebem `X-RateLimit-Limit` e `X-RateLimit-Remaining`.
  - Requisições bloqueadas recebem `429 Too Many Requests`, cabeçalho `Retry-After` (em segundos) e corpo RFC 7807 (`application/problem+json`).
- **Limite por chave**: usa o cabeçalho configurado (`X-API-Key` por padrão) e cai para `remoteAddr` quando ausente (sem confiar cegamente em `X-Forwarded-For`).
- **Expiração de chaves ociosas + memória limitada**: chaves inativas além de `idle-ttl` expiram; quando `activeKeyCount` atinge `max-keys`, chaves expiradas são removidas e, se necessário, a chave menos recentemente acessada é descartada para manter o uso de memória estritamente limitado.
- **Concorrência testada**: 50 threads simultâneas na mesma chave respeitam exatamente a capacidade configurada.

### Endpoints da aplicação de exemplo (`rate-limiter-demo`)

| Método | Caminho | Descrição |
|---|---|---|
| `GET` | `/api/v1/echo?message=hello` | Endpoint protegido pelo filtro (padrão no demo: 3 requisições / 30s por chave) |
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
# 1. Três chamadas permitidas para a chave "client-1" (capacity = 3)
1..3 | ForEach-Object {
  $r = Invoke-WebRequest -Uri "http://localhost:8080/api/v1/echo?message=ping$_" -Headers @{ "X-API-Key" = "client-1" }
  Write-Output "Call $_ -> HTTP $($r.StatusCode) Remaining=$($r.Headers['X-RateLimit-Remaining'])"
}

# 2. Quarta chamada -> 429 Too Many Requests com Retry-After
try {
  Invoke-WebRequest -Uri "http://localhost:8080/api/v1/echo?message=ping4" -Headers @{ "X-API-Key" = "client-1" }
} catch {
  $resp = $_.Exception.Response
  Write-Output "Call 4 -> HTTP $([int]$resp.StatusCode) Retry-After=$($resp.Headers['Retry-After'])"
}

# 3. Outra chave continua liberada (200) e /health nunca é bloqueado
Invoke-RestMethod -Uri "http://localhost:8080/api/v1/echo?message=other" -Headers @{ "X-API-Key" = "client-2" }
Invoke-RestMethod -Uri "http://localhost:8080/health"
```

### Exemplos rápidos (Linux / macOS `curl`)

```bash
for i in 1 2 3 4; do
  curl -i -s -H "X-API-Key: client-1" "http://localhost:8080/api/v1/echo?message=ping$i" | head -n 6
  echo "---"
done

curl -s http://localhost:8080/health
```

### Decisões técnicas e limitações

- **Estado local em memória (single-instance)**: adequado para instância única ou demonstração; em arquiteturas com múltiplas réplicas, cada instância mantém seu próprio contador (para limite global distribuído seria necessário um store compartilhado como Redis).
- **Sem limpeza por thread em background**: a expiração de chaves ociosas ocorre sob demanda ao acessar a chave ou ao atingir `max-keys` (também exposta via `RateLimiter.evictExpired()`).
- **Sem suporte a Spring WebFlux**: o filtro incluído destina-se a aplicações Spring MVC (Servlet).
- **Resolução de IP sem `X-Forwarded-For`**: `DefaultRateLimitKeyResolver` usa `getRemoteAddr()` quando o cabeçalho de chave não está presente, evitando falsificação de cabeçalhos; aplicações atrás de proxy confiável devem configurar `ForwardedHeaderFilter` ou registrar um `RateLimitKeyResolver` próprio.

---

<a id="english"></a>
## English

Multi-module Maven project in Java 21 + Spring Boot 3.5 consisting of a **reusable starter** (`rate-limiter-starter`) with in-memory **Token Bucket** auto-configuration and a **demo application** (`rate-limiter-demo`).

### Modules

- **`rate-limiter-starter`**: `TokenBucketRateLimiter` with injectable `Clock`, servlet `RateLimitFilter`, pluggable `RateLimitKeyResolver`, and Spring Boot auto-configuration via `AutoConfiguration.imports`.
- **`rate-limiter-demo`**: Spring Boot application depending on the starter, exposing `/api/v1/echo` (rate-limited) and `/health` (excluded).

### What the code implements

- **Configurable Token Bucket**: properties `rate-limiter.capacity`, `rate-limiter.refill-tokens`, `rate-limiter.refill-period`, `rate-limiter.idle-ttl`, `rate-limiter.max-keys`, `rate-limiter.key-header`, and `rate-limiter.exclude-paths`.
- **Injectable clock (`java.time.Clock`)**: tests advance time deterministically without `Thread.sleep`.
- **Standardized HTTP responses**:
  - Allowed requests include `X-RateLimit-Limit` and `X-RateLimit-Remaining`.
  - Rejected requests return `429 Too Many Requests`, `Retry-After` (in seconds), and an RFC 7807 `ProblemDetail` (`application/problem+json`) body.
- **Per-key limiting**: resolves the key from the configured header (`X-API-Key` by default) and falls back to `remoteAddr` (never blindly trusting `X-Forwarded-For`).
- **Idle key expiration & bounded memory**: keys idle longer than `idle-ttl` expire; once `activeKeyCount` reaches `max-keys`, expired keys are evicted first and, if still full, the least-recently-accessed key is removed to strictly bound memory.
- **Tested concurrency**: 50 concurrent threads hitting the same key respect the configured capacity exactly.

### Demo application endpoints (`rate-limiter-demo`)

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/v1/echo?message=hello` | Rate-limited endpoint (demo default: 3 requests / 30s per key) |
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
# 1. Three allowed requests for key "client-1" (capacity = 3)
1..3 | ForEach-Object {
  $r = Invoke-WebRequest -Uri "http://localhost:8080/api/v1/echo?message=ping$_" -Headers @{ "X-API-Key" = "client-1" }
  Write-Output "Call $_ -> HTTP $($r.StatusCode) Remaining=$($r.Headers['X-RateLimit-Remaining'])"
}

# 2. Fourth request -> 429 Too Many Requests with Retry-After
try {
  Invoke-WebRequest -Uri "http://localhost:8080/api/v1/echo?message=ping4" -Headers @{ "X-API-Key" = "client-1" }
} catch {
  $resp = $_.Exception.Response
  Write-Output "Call 4 -> HTTP $([int]$resp.StatusCode) Retry-After=$($resp.Headers['Retry-After'])"
}

# 3. Another key is still allowed (200) and /health is never rate-limited
Invoke-RestMethod -Uri "http://localhost:8080/api/v1/echo?message=other" -Headers @{ "X-API-Key" = "client-2" }
Invoke-RestMethod -Uri "http://localhost:8080/health"
```

### Quick examples (Linux / macOS `curl`)

```bash
for i in 1 2 3 4; do
  curl -i -s -H "X-API-Key: client-1" "http://localhost:8080/api/v1/echo?message=ping$i" | head -n 6
  echo "---"
done

curl -s http://localhost:8080/health
```

### Technical decisions and limitations

- **In-memory single-instance state**: suited for single-instance services or local demos; across multiple replicas each JVM keeps its own buckets (global rate limiting requires a shared store such as Redis).
- **No background cleanup thread**: idle key expiration happens lazily on access or when reaching `max-keys` (also available via `RateLimiter.evictExpired()`).
- **Servlet-only filter**: the built-in filter targets Spring MVC (Servlet) and does not include a reactive WebFlux filter.
- **No blind `X-Forwarded-For` trust**: `DefaultRateLimitKeyResolver` falls back to `getRemoteAddr()` to prevent header spoofing; apps behind trusted proxies should enable `ForwardedHeaderFilter` or provide a custom `RateLimitKeyResolver` bean.
