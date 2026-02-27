# API 中转平台 · 完整技术方案

## 目标

> ✅ 支持 10 万注册用户
> ✅ 高峰期数千并发生成
> ✅ API Pool 调度
> ✅ 流式返回
> ✅ 异步排队
> ✅ 可水平扩展
> ✅ 基于 Java 技术栈
> ✅ 使用 Redis / MySQL / RabbitMQ / Docker / Nginx

---

# 一、总体架构（分层设计）

整体采用：

> **网关层 + 业务层 + 调度层 + 执行层 + 存储层**

```
                    ┌──────────────┐
                    │    Client    │
                    └───────┬──────┘
                            │ HTTPS
                        Nginx (LB + SSL终止)
                            │
        ┌───────────────────┼───────────────────┐
        ▼                   ▼                   ▼
   API Gateway         API Gateway         API Gateway
   (Spring WebFlux)   (Spring WebFlux)   (Spring WebFlux)
        │
        ▼
   Auth + Rate Limit (Redis)
        │
        ├──────────────────────┐
        ▼                      ▼
   同步返回路径            异步排队路径
   (SSE直连)              Task Service → RabbitMQ → Worker Cluster
                                                          │
                                                    Key Scheduler
                                                          │
                                                   上游 AI API
                                                   (Claude/OpenAI/Gemini)
                                                          │
                                                    SSE Push / WebSocket
                                                          │
                                                        Client

        ┌─────────────────────────────────────┐
        │            存储层                    │
        │  MySQL(主从)  Redis(Cluster)          │
        │  RabbitMQ(集群)  对象存储(可选)        │
        └─────────────────────────────────────┘

        ┌─────────────────────────────────────┐
        │          可观测性                    │
        │  Prometheus + Grafana + AlertManager │
        │  ELK / Loki  Zipkin(链路追踪)        │
        └─────────────────────────────────────┘

        ┌─────────────────────────────────────┐
        │           Admin 后台                 │
        │  Key 管理  用户管理  配额管理  监控大盘  │
        └─────────────────────────────────────┘
```

---

# 二、技术栈选择

| 层级       | 技术                                          | 备注                        |
| -------- | ------------------------------------------- | ------------------------- |
| 语言       | Java 21                                     | LTS，全面采用虚拟线程（Virtual Threads） |
| 框架       | Spring Boot 3.4.1 + WebFlux (Gateway)       | 网关层非阻塞，业务层 Spring MVC + 虚拟线程 |
| 异步模型     | Project Reactor / Virtual Threads           | 网关层响应式，业务层并发阻塞模型        |
| API 网关   | Spring Cloud Gateway                        | 统一鉴权、限流、动态路由            |
| 缓存       | Redis 7 + Redisson                          | 限流 / Key 池 / 异步流式队列      |
| 数据库      | MySQL 8                                     | 任务持久化与配额管理              |
| 消息队列     | RabbitMQ                                    | 任务异步化与优先级调度             |
| 容器化     | Docker + K8s                                | 水平扩容与弹性伸缩               |

---

# 三、核心模块设计

---

## 1️⃣ 网关层（Nginx）

**作用：**
- HTTPS 终止（Let's Encrypt / 商业证书）
- 负载均衡（upstream 轮询 / 最少连接）
- 限制连接数（防 DDoS）
- 关闭缓冲（流式透传必须）

**关键配置：**
```nginx
upstream api_backend {
    least_conn;
    server api1:8080;
    server api2:8080;
    server api3:8080;
    server api4:8080;
    keepalive 64;
}

server {
    listen 443 ssl;
    ssl_certificate     /etc/ssl/cert.pem;
    ssl_certificate_key /etc/ssl/key.pem;

    # 流式透传必须关闭缓冲
    proxy_buffering        off;
    proxy_cache            off;
    proxy_read_timeout     300s;
    proxy_send_timeout     300s;

    # 防爬限连接
    limit_conn_zone $binary_remote_addr zone=conn_limit:10m;
    limit_conn conn_limit 20;

    location /v1/ {
        proxy_pass         http://api_backend;
        proxy_http_version 1.1;
        proxy_set_header   Connection "";
        proxy_set_header   X-Real-IP $remote_addr;
        # SSE 必须
        proxy_set_header   Accept-Encoding "";
    }
}
```

**部署：** 2 台 Nginx + Keepalived VIP 高可用

---

## 2️⃣ API Gateway（Spring Cloud Gateway）

**职责：**
1. **全局鉴权**：`AuthGlobalFilter` 支持 JWT (Dashboard) 和 API Key (`pk-` 格式) 双重验证。
2. **限流控制**：集成 Redis 滑动窗口限流。
3. **关键信息透传**：鉴权后将 `X-User-Id` 和 `X-User-Plan` 注入请求头透传给业务层。
4. **动态路由**：根据路径路由到不同的业务模块。

**关键代码实现：**
- `AuthGlobalFilter`：最高优先级执行，处理 Token 解析与校验。
- `RateLimiterConfig`：定义基于用户维度的限流规则。

---

## 3️⃣ 用户鉴权与 API Key 体系

> 这是方案中最容易被忽略、却是平台核心的一层。

### 用户注册/登录

```
用户注册 → 邮箱验证 → 分配 user_api_key（平台自己发的 key）
用户请求 → 携带 Authorization: Bearer <user_api_key>
           → 网关验证 → 查 Redis 缓存（命中）/ 查 MySQL（未命中）
           → 解析出 user_id、套餐、配额
```

### 用户 API Key 设计

| 字段             | 说明                                |
| -------------- | --------------------------------- |
| user_api_key   | 格式：`pk-{uuid}` 或 `sk-{base62}`   |
| 存储方式           | MySQL 存哈希值（bcrypt），不存明文            |
| 缓存             | Redis 存 user_id + 套餐信息，TTL 5 分钟   |
| 支持多 key        | 一个用户可创建多个 API Key，可独立吊销           |

### JWT（管理后台 / 前端 Dashboard 使用）

- 用于 Admin 后台、用户 Dashboard 登录
- Access Token：15 分钟
- Refresh Token：7 天，存 Redis（支持强制吊销）

---

## 4️⃣ Redis（核心组件）

### ✅ 1. 用户限流

**滑动窗口（Lua 脚本保证原子性）：**
```lua
-- key: rate_limit:{user_id}:{window}
-- 滑动窗口限流
local key = KEYS[1]
local now = tonumber(ARGV[1])
local window = tonumber(ARGV[2])  -- 窗口大小（秒）
local limit = tonumber(ARGV[3])

redis.call('ZREMRANGEBYSCORE', key, 0, now - window * 1000)
local count = redis.call('ZCARD', key)
if count < limit then
    redis.call('ZADD', key, now, now)
    redis.call('EXPIRE', key, window)
    return 1
end
return 0
```

**限流维度：**
- 用户 RPM（每分钟请求数）
- 用户 TPM（每分钟 Token 数）
- 用户日配额（每日 Token 上限）
- IP 级限流（防止 key 泄露滥用）

### ✅ 2. Key 状态存储（Hash）

```
key: ai_key:{key_id}
field:
  provider          claude / openai / gemini
  status            active / cooldown / disabled
  rpm_limit         60
  tpm_limit         100000
  current_rpm       12          ← 每分钟重置
  current_tpm       45000       ← 每分钟重置
  cooldown_until    1700000000  ← Unix timestamp
  health_score      95          ← 0-100，影响调度权重
  total_tokens      1234567     ← 累计用量
  error_count_1m    0           ← 最近1分钟错误数
```

### ✅ 3. 排队与 Session 状态

```
key: task:{task_id}:status    → pending / processing / done / failed
key: task:{task_id}:progress  → 已生成 token 数
key: ws_session:{task_id}     → WebSocket session ID（路由到哪台 WS 服务）
key: user_queue_pos:{user_id} → 当前排队位置（用于前端展示）
```

### ✅ 4. 配额实时扣减

```
key: quota:{user_id}:daily   → 今日剩余 Token（原子 DECRBY）
key: quota:{user_id}:monthly → 本月剩余 Token
```

**必须使用 Redis Cluster（3 主 3 从）**，否则单点故障导致全平台无法鉴权。

---

## 5️⃣ MySQL（持久化层）

**采用主从架构：写主库，读从库。**

### 完整表设计

**用户表 `t_user`**
```sql
CREATE TABLE t_user (
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    email        VARCHAR(100) UNIQUE NOT NULL,
    nickname     VARCHAR(50),
    password_hash VARCHAR(100),          -- bcrypt
    plan_id      INT DEFAULT 1,          -- 套餐 ID
    status       TINYINT DEFAULT 1,      -- 1正常 0禁用
    created_at   DATETIME DEFAULT NOW(),
    updated_at   DATETIME DEFAULT NOW() ON UPDATE NOW()
);
```

**用户 API Key 表 `t_user_api_key`**
```sql
CREATE TABLE t_user_api_key (
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id      BIGINT NOT NULL,
    key_name     VARCHAR(50),            -- 用户自定义名称
    key_hash     VARCHAR(100) NOT NULL,  -- bcrypt 哈希，不存明文
    key_prefix   VARCHAR(10),            -- 展示用前缀，如 pk-abc1
    status       TINYINT DEFAULT 1,      -- 1启用 0禁用
    last_used_at DATETIME,
    created_at   DATETIME DEFAULT NOW(),
    INDEX idx_user_id (user_id)
);
```

**套餐表 `t_plan`**
```sql
CREATE TABLE t_plan (
    id              INT PRIMARY KEY AUTO_INCREMENT,
    name            VARCHAR(50),         -- 免费版 / 基础版 / 专业版
    daily_token_limit   BIGINT,          -- 每日 Token 上限，-1 无限
    monthly_token_limit BIGINT,
    rpm_limit       INT,                 -- 用户级 RPM
    tpm_limit       INT,                 -- 用户级 TPM
    priority        TINYINT DEFAULT 1,   -- 队列优先级
    price_monthly   DECIMAL(10,2)
);
```

**配额记录表 `t_quota_record`**
```sql
CREATE TABLE t_quota_record (
    id         BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id    BIGINT NOT NULL,
    task_id    VARCHAR(36),
    model      VARCHAR(50),
    input_tokens  INT,
    output_tokens INT,
    total_tokens  INT,
    recorded_at   DATETIME DEFAULT NOW(),
    INDEX idx_user_date (user_id, recorded_at)
);
```

**任务表 `t_task`**
```sql
CREATE TABLE t_task (
    id           VARCHAR(36) PRIMARY KEY,   -- UUID
    user_id      BIGINT NOT NULL,
    model        VARCHAR(50),
    provider     VARCHAR(20),
    status       VARCHAR(20) DEFAULT 'pending',
    -- pending / queued / processing / done / failed / cancelled
    input_tokens   INT,
    output_tokens  INT,
    upstream_key_id BIGINT,
    error_msg    VARCHAR(500),
    queued_at    DATETIME,
    started_at   DATETIME,
    finished_at  DATETIME,
    created_at   DATETIME DEFAULT NOW(),
    INDEX idx_user_id (user_id),
    INDEX idx_status (status),
    INDEX idx_created_at (created_at)
);
```

**上游 Key 表 `t_upstream_key`**
```sql
CREATE TABLE t_upstream_key (
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    provider     VARCHAR(20) NOT NULL,    -- claude / openai / gemini
    key_alias    VARCHAR(50),            -- 备注名
    key_value    TEXT NOT NULL,          -- 加密存储（AES-256）
    status       TINYINT DEFAULT 1,      -- 1可用 0禁用
    rpm_limit    INT,
    tpm_limit    INT,
    monthly_budget DECIMAL(10,2),        -- 月预算（美元）
    monthly_usage  DECIMAL(10,4),        -- 本月用量
    total_tokens   BIGINT DEFAULT 0,
    last_used_at   DATETIME,
    created_at     DATETIME DEFAULT NOW()
);
```

**Key 健康日志 `t_key_health_log`**
```sql
CREATE TABLE t_key_health_log (
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    key_id       BIGINT NOT NULL,
    check_type   VARCHAR(20),   -- heartbeat / error
    http_code    INT,
    latency_ms   INT,
    error_msg    VARCHAR(200),
    checked_at   DATETIME DEFAULT NOW(),
    INDEX idx_key_id (key_id)
);
```

---

## 6️⃣ RabbitMQ（任务队列）

### Exchange / Queue 设计

```
Exchange: ai.tasks (direct)

Queues:
  ai.tasks.claude.priority    ← 高优先级用户（专业版）
  ai.tasks.claude.normal      ← 普通用户
  ai.tasks.openai.normal
  ai.tasks.gemini.normal

Dead Letter Exchange: ai.tasks.dlx
Dead Letter Queue:    ai.tasks.dead    ← 失败任务转入，人工排查
```

### 消息体结构

```json
{
  "task_id": "uuid",
  "user_id": 12345,
  "model": "claude-opus-4-6",
  "provider": "claude",
  "messages": [...],
  "max_tokens": 4096,
  "stream": true,
  "priority": 1,
  "enqueued_at": 1700000000000,
  "deadline_ms": 60000
}
```

### 关键配置

- **消息 TTL**：60 秒（超时进 DLQ，通知用户排队超时）
- **prefetch count**：每个 Worker 预取 1 条（防止任务堆积在单 Worker）
- **手动 ack**：任务完成或确认失败后才 ack，防止消息丢失
- **优先级队列**：`x-max-priority: 10`，高优先级用户消息优先消费

---

## 7️⃣ Key Scheduler（调度模块）

### 调度算法（加权最优选择）

```
候选 key 筛选条件：
  1. status = active
  2. current_rpm < rpm_limit * 0.9   ← 留 10% 余量
  3. current_tpm < tpm_limit * 0.9
  4. cooldown_until < now

评分（越高越优先）：
  score = health_score * 0.4
        + (1 - current_rpm/rpm_limit) * 0.3
        + (1 - current_tpm/tpm_limit) * 0.3

选出 score 最高的 key
```

### 分布式并发控制

**使用 Redisson 分布式锁防止多 Worker 同时选同一个 key 超限：**

```java
// 伪代码
RLock lock = redisson.getLock("key_scheduler_lock");
try {
    lock.lock(500, TimeUnit.MILLISECONDS);  // 最多等 500ms
    UpstreamKey key = selectBestKey(provider, model);
    if (key == null) throw new NoAvailableKeyException();
    // 原子递增使用计数
    redisTemplate.opsForHash().increment("ai_key:" + key.getId(), "current_rpm", 1);
    return key;
} finally {
    lock.unlock();
}
```

### Key 健康检测（独立定时任务）

```
每 30 秒：
  → 对所有 active key 发一次最小请求（token-count 接口或极小 completion）
  → 记录延迟、HTTP 状态码
  → 连续 3 次失败 → health_score 降为 0 → 触发告警
  → 连续 5 次成功 → 自动恢复

每分钟：
  → 重置 current_rpm、current_tpm
  → 同步到 MySQL（monthly_usage 累计）
```

---

## 8️⃣ Worker 集群（核心执行层）

**独立服务，可单独水平扩容。**

### 执行流程

```
1. 从 RabbitMQ 取任务（prefetch=1）
2. 检查任务是否超时（deadline_ms）→ 超时直接 nack + 通知用户
3. 调用 Key Scheduler 选 key
4. 使用 WebClient 调用上游 API（非阻塞 + 流式）
5. 每个 chunk 立即推送到 WebSocket/SSE 服务
6. 完成后：
   - 统计 token 用量
   - 更新 MySQL 任务状态
   - 扣减 Redis 用户配额
   - ACK 消息
7. 异常处理：
   - 429 → 触发 Key 冷却 + 重新入队（同一任务）
   - 5xx → 重试最多 3 次（指数退避）→ 仍失败进 DLQ
   - 网络超时 → nack，消息重新入队
```

### WebClient 配置（关键）

```java
WebClient client = WebClient.builder()
    .codecs(c -> c.defaultCodecs().maxInMemorySize(1))  // 流式不缓存
    .clientConnector(new ReactorClientHttpConnector(
        HttpClient.create()
            .responseTimeout(Duration.ofSeconds(120))
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 5000)
    ))
    .build();
```

---

## 9️⃣ SSE 推送服务

**实现机制：虚拟线程 + Redis 阻塞弹出（BLPOP）**

1. **工作原理**：
   - 业务层接收到请求后，通过 `ChatService` 创建任务并发布到 RabbitMQ。
   - 随后开启一个 SSE 连接。
   - 利用 JDK 21 的**虚拟线程**（Virtual Threads），每个连接对应一个轻量级线程，阻塞调用 `redis.pollChunk(taskId)`。
   - Worker 层将上游生成的 chunk 通过 `LPUSH` 推入 `stream:{taskId}` 列表。
   - 业务层实时感应并推送到客户端。

2. **为什么使用 Redis List 而非 Pub/Sub**：
   - **可靠性**：List 模型在消费端短时间断连时，数据会暂存在 List 中，不会丢失。
   - **解耦**：生产者（Worker）和消费者（Service）通过 taskId 列表天然隔离。
   - **性能**：在虚拟线程支持下，大规模 BLPOP 操作性能极高且资源占用极低。

3. **异常处理**：
   - `[DONE]`：表示生成正常结束。
   - `[ERROR]:...`：表示生成过程中出现异常，推送到客户端后关闭连接。
   - 超时：120 秒内无数据产生，自动关闭 SseEmitter。

---

## 🔟 多模型 / 多供应商支持

### 供应商抽象层

```java
public interface AiProvider {
    String getName();               // "claude" / "openai" / "gemini"
    Flux<String> streamChat(AiRequest request, String apiKey);
    Mono<Integer> countTokens(AiRequest request);
}

// 实现：ClaudeProvider / OpenAiProvider / GeminiProvider
// 通过 provider 字段路由
```

### 模型路由规则

```
用户请求 model = "gpt-4o"      → 路由到 OpenAI Provider
用户请求 model = "claude-*"   → 路由到 Claude Provider
用户请求 model = "gemini-*"   → 路由到 Gemini Provider
```

### OpenAI 兼容接口

> 建议对外暴露 OpenAI 格式，方便用户无缝接入：

```
POST /v1/chat/completions    ← OpenAI 标准格式
POST /v1/messages            ← Claude 原生格式

内部统一转换为平台标准格式再路由
```

---

# 四、扩容设计

**目标：10 万注册用户，日活 20%（2 万），峰值同时生成 3000**

| 服务              | 实例数    | 规格建议       |
| --------------- | ------ | ---------- |
| Nginx           | 2      | 4C 8G      |
| API Gateway     | 4      | 4C 8G      |
| Worker          | 8      | 8C 16G     |
| SSE 推送服务        | 4      | 4C 8G      |
| Key Scheduler   | 2      | 2C 4G（主备）  |
| Redis Cluster   | 3 主 3 从 | 8C 32G/节点  |
| MySQL           | 1 主 2 从 | 16C 64G    |
| RabbitMQ        | 3 节点   | 4C 8G      |
| Admin 后台        | 2      | 2C 4G      |

**全部 Docker 化，K8s 管理（生产环境）**

### K8s HPA 配置（Worker 自动扩缩容）

```yaml
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata:
  name: worker-hpa
spec:
  scaleTargetRef:
    apiVersion: apps/v1
    kind: Deployment
    name: ai-worker
  minReplicas: 4
  maxReplicas: 20
  metrics:
    - type: External
      external:
        metric:
          name: rabbitmq_queue_depth
        target:
          type: Value
          value: "100"   # 队列深度超 100 时扩容
```

---

# 五、关键技术点

---

## 1️⃣ 流式透传

```
Worker 读 Claude SSE 流
  → 每个 data: chunk 立即 publish 到 Redis Pub/Sub
  → SSE 服务 subscribe → 立即 write 到 HTTP 响应流
  → 不缓存完整响应，不等生成结束

关键：所有中间层禁止缓冲
  Nginx: proxy_buffering off
  Spring WebFlux: Flux<String> 逐 token 发射
  WebClient: 流式读取
```

---

## 2️⃣ 三层超时控制

| 层次        | 超时时间  | 触发动作                |
| --------- | ----- | ------------------- |
| 排队等待超时    | 60 秒  | 消息 TTL 到期进 DLQ，通知用户 |
| 上游响应首 token | 10 秒  | Worker 取消请求，重试或报错   |
| 整体任务生命周期  | 120 秒 | 强制终止，记录超时日志         |

---

## 3️⃣ 熔断机制（Resilience4j）

```java
// 对每个上游 key 独立配置熔断器
CircuitBreakerConfig config = CircuitBreakerConfig.custom()
    .slidingWindowSize(10)
    .failureRateThreshold(50)       // 10次内50%失败触发熔断
    .waitDurationInOpenState(Duration.ofSeconds(30))
    .build();
```

**熔断触发条件：**
- 收到 429 → key 冷却 60 秒（非熔断，正常限流处理）
- 5 秒内 50% 请求 5xx → key 熔断 30 秒
- 连续 5 次 timeout → key 熔断 60 秒，触发告警

---

## 4️⃣ 成本监控

**实时统计（Redis + 定时落库 MySQL）：**

```
每请求完成：
  HINCRBY cost:{key_id}:hourly   token_count {delta}
  HINCRBY cost:{user_id}:daily   token_count {delta}
  HINCRBY cost:global:hourly     token_count {delta}

每小时：
  → 计算 burn rate（token/hour）
  → 对比预算阈值
  → 超 80% → 告警
  → 超 100% → 暂停该 key / 通知管理员
```

**Grafana 监控面板指标：**
- 实时 QPS / 排队深度 / Worker 利用率
- 每分钟 Token 消耗（按 key / 用户 / 模型分维度）
- Key 健康度趋势
- 用户配额使用率分布

---

## 5️⃣ 安全加固

| 威胁          | 防护措施                                                  |
| ----------- | ----------------------------------------------------- |
| API Key 泄露  | 用户 key 存哈希，上游 key AES-256 加密存储                        |
| 暴力破解        | 登录失败 5 次 → 锁定 5 分钟（Redis 计数）                          |
| SQL 注入      | MyBatis 参数化查询，禁止字符串拼接 SQL                             |
| Prompt 注入   | 对 system/user message 做基础内容过滤（可选接入内容审核 API）            |
| DDoS        | Nginx limit_conn + 云 WAF                              |
| 敏感数据泄露      | 日志脱敏（不打印 API Key、用户消息内容）                              |
| 越权访问        | 所有接口校验 user_id 归属（task 只能被创建者查询）                      |
| 中间人攻击       | 全站 HTTPS，HSTS                                         |

---

# 六、Admin 管理后台

**独立部署，仅内网可访问（或 IP 白名单）。**

### 功能模块

| 模块      | 功能                                        |
| ------- | ----------------------------------------- |
| Key 管理  | 新增/删除/禁用上游 key，查看健康状态、用量、余额               |
| 用户管理   | 查询用户、修改套餐、强制吊销 API Key、查看用量                |
| 配额管理   | 设置套餐配额、给特定用户手动充值 Token                     |
| 监控大盘   | 实时 QPS、队列深度、Worker 状态、Key 健康度             |
| 任务日志   | 查询任务历史、失败原因、Token 用量                       |
| 配置管理   | 动态调整限流参数（对接 Nacos），无需重启                    |
| 告警配置   | 设置告警阈值，配置通知渠道（钉钉 / 邮件 / PagerDuty）        |

---

# 七、CI/CD 流水线

```
开发者 push → GitHub/GitLab
  → 触发 CI Pipeline（GitHub Actions / GitLab CI）
      ├── 单元测试 + 集成测试
      ├── 代码质量扫描（SonarQube）
      ├── 构建 Docker 镜像
      └── 推送到镜像仓库（Harbor）

  → 触发 CD Pipeline
      ├── 测试环境：自动部署
      └── 生产环境：手动审批 → 滚动更新（K8s rolling update）
                              → 金丝雀发布（可选）
                              → 自动回滚（健康检查失败）
```

---

# 八、扩容设计原则

**为什么这种架构能支撑 10 万用户？**

- 所有 AI 生成是**异步**：请求立即返回 task_id，不占 HTTP 线程
- **队列**解耦 API 层与 Worker 层，峰值流量被平滑消化
- Key 调度**集中管理**：杜绝超限，最大化 key 利用率
- **Worker** 可随队列深度水平扩容（K8s HPA 自动）
- **SSE 服务**独立扩容，与业务逻辑解耦
- 瓶颈只在上游 API 限额 + Key 数量，不在服务器

---

---

# 十、下一步改造与优化计划

## 1️⃣ 技术架构升级
- **Structured Concurrency**：在 Worker 内部引入 JDK 21 结构化并发，更优雅地管理并发请求与日志。
- **配置中心接入**：引入 Nacos，实现 Key 池参数、限流阈值的秒级动态生效。

## 2️⃣ 业务功能增强
- **多级配额管理**：在现有的每日配额（Daily Quota）基础上，增加月度配合（Monthly Quota）与总预算控制。
- **渠道分组调度**：支持将用户分配到特定的 Key 组（如 Pro 用户使用专属高级渠道）。
- **内容审核集成**：对接第三方合规 API，对输入输出内容进行自动化审核。

## 3️⃣ 监控与可观测性
- **指标埋点优化**：深化 Prometheus 埋点，记录每个上游 Key 的详细延迟分布（P99/P95）。
- **慢调用告警**：当某个上游 Key 持续响应缓慢时，自动降低其健康评分并发送通知。

---

# 十一、关键优化点总结

| 优化项 | 说明 | 状态 |
| :--- | :--- | :--- |
| **虚拟线程支持** | 全面使用 JDK 21 虚拟线程替代线程池，大幅降低 I/O 密集型任务的资源占用。 | ✅ 已实现 |
| **Redis 队列流式传输** | 使用 `LPUSH/BLPOP` 替代 Pub/Sub，保证了流式数据的可靠性与消费弹性。 | ✅ 已实现 |
| **动态 Key 调度评分** | 基于健康度、RPM、TPM 实时加权计算 score，确保请求始终打在状态最优的 Key 上。 | ✅ 已实现 |
| **AES 加密存储** | 上游 API Key 在数据库中加密存储，仅在内存调度时解密，保障核心资产安全。 | ✅ 已实现 |
| **自动化健康检测** | 独立服务定时自检，对 401/403 异常 Key 秒级下线，对 429 自动开启冷却。 | ✅ 已实现 |

---

# 十、总结

这不是一个"简单 API 转发"。

它本质是：

> **分布式异步任务调度系统 + 多供应商路由网关 + 流式推送系统 + 计费与配额平台**

**核心复杂度排序：**

1. Key 调度的并发安全（最难）
2. 流式透传的全链路不缓冲
3. 用户配额的实时准确扣减
4. 上游 429 的优雅熔断与恢复
5. 万级 SSE 连接的内存管理
