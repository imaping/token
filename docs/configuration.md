# 配置参考

> **快速参考**: imaping-token 完整配置项列表和使用指南
> **最后更新**: 2026-03-19
> **版本**: 0.0.6-SNAPSHOT

---

## 目录

- [1. 配置概览](#1-配置概览)
- [2. Token 基础配置](#2-token-基础配置)
- [3. Token 注册表配置](#3-token-注册表配置)
  - [3.1 注册表核心配置](#31-注册表核心配置)
  - [3.2 内存注册表配置](#32-内存注册表配置)
  - [3.3 Redis 注册表配置](#33-redis-注册表配置)
  - [3.4 数据库 (JDBC) 注册表配置](#34-数据库-jdbc-注册表配置)
  - [3.5 并发会话控制配置](#35-并发会话控制配置)
  - [3.6 注册表清理器配置](#36-注册表清理器配置)
- [4. 访问令牌配置](#4-访问令牌配置)
- [5. Refresh Token 配置](#5-refresh-token-配置)
- [6. 调度配置](#6-调度配置)
- [7. 配置场景示例](#7-配置场景示例)
  - [7.1 开发环境配置](#71-开发环境配置)
  - [7.2 生产环境配置](#72-生产环境配置)
  - [7.3 集群部署配置](#73-集群部署配置)
  - [7.4 性能优化配置](#74-性能优化配置)

---

## 1. 配置概览

imaping-token 使用 Spring Boot 的 `@ConfigurationProperties` 机制,所有配置项都以 `imaping.token.*` 为前缀。

### 配置方式

支持三种配置方式:

**方式 1: application.yml (推荐)**
```yaml
imaping:
  token:
    accessTokenName: access_token
    accessToken:
      timeToKillInSeconds: PT2H
```

**方式 2: application.properties**
```properties
imaping.token.accessTokenName=access_token
imaping.token.accessToken.timeToKillInSeconds=PT2H
```

**方式 3: 环境变量**
```bash
export IMAPING_TOKEN_ACCESSTOKENNAME=access_token
export IMAPING_TOKEN_ACCESSTOKEN_TIMETOKILLINSECONDS=PT2H
```

### 配置优先级

按优先级从高到低:
1. 命令行参数 (`--imaping.token.accessTokenName=xxx`)
2. 环境变量 (`IMAPING_TOKEN_ACCESSTOKENNAME`)
3. `application.yml` / `application.properties`
4. 代码中的默认值

---

## 2. Token 基础配置

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.accessTokenName` | `String` | `"access_token"` | Token 名称,用于 Cookie 和 Header 的键名。防止部署在同一域名下的多个系统 Token 冲突 | `"my_app_token"` |

**配置说明:**

- **accessTokenName**: Token 的标识名称,影响以下场景:
  - Cookie 中的键名: `Set-Cookie: {accessTokenName}={tokenValue}`
  - HTTP Header 中的键名: `Authorization: Bearer {tokenValue}` 或 `{accessTokenName}: {tokenValue}`
  - URL 参数中的键名: `?{accessTokenName}={tokenValue}`

**使用场景:**

当多个应用部署在同一域名下时,为避免 Token 冲突,应为每个应用配置不同的 `accessTokenName`。

**示例:**
```yaml
imaping:
  token:
        accessTokenName: admin_token  # 管理后台使用 "admin_token"
```

---

## 3. Token 注册表配置

Token 注册表 (TokenRegistry) 负责存储和管理 Token,支持内存和 Redis 两种存储方式。

### 3.1 注册表核心配置

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.registry.core.enableLocking` | `boolean` | `true` | 是否启用分布式锁。在分布式环境中,防止并发操作导致的数据不一致 | `true` |

**配置说明:**

- **enableLocking**:
  - `true`: 启用注册表锁保护
  - `false`: 禁用锁,适用于单机部署或明确接受并发竞争的场景
  - `imaping.token.registry.redis.enabled=true` 且 `enableLocking=true` 时,框架会通过 `RedisLockRegistry` 提供 Redis 分布式锁
  - 使用内存注册表且 `enableLocking=true` 时,只会使用 JVM 本地锁,不能跨实例保证同账号单登
  - 多实例部署下如果要全局保证并发会话控制,必须同时启用 Redis 注册表和锁

**使用场景:**

- **生产环境 (集群部署)**: 必须启用 (`true`)
- **开发环境 (单机)**: 可以禁用 (`false`) 以提升性能
- **高并发场景**: 启用锁可能影响性能,需根据实际情况权衡

**示例:**
```yaml
imaping:
  token:
        registry:
          core:
            enableLocking: true  # 生产环境启用分布式锁
```

### 3.2 内存注册表配置

内存注册表使用 `ConcurrentHashMap` 存储 Token,适用于单机应用。

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.registry.inMemory.cache` | `boolean` | `true` | 是否启用缓存自动过期清理。使用 Caffeine 缓存,Token 过期后自动移除 | `true` |
| `imaping.token.registry.inMemory.initialCapacity` | `int` | `1000` | 内存存储的初始容量。预估的 Token 数量,避免频繁扩容 | `5000` |
| `imaping.token.registry.inMemory.loadFactor` | `int` | `1` | 负载因子。控制何时触发扩容,值越小越早扩容 | `1` |
| `imaping.token.registry.inMemory.concurrency` | `int` | `20` | 并发级别。预估的并发更新线程数,影响内部分段锁数量 | `50` |

**配置说明:**

- **cache**:
  - `true`: 使用 `CachingTokenRegistry` (基于 Caffeine),Token 过期后自动清理,无需后台定时任务
  - `false`: 使用 `DefaultTokenRegistry` (基于 ConcurrentHashMap),需要配合定时清理器使用

- **initialCapacity**:
  - 设置为预估的峰值 Token 数量可以减少扩容开销
  - 过小会导致频繁扩容,影响性能
  - 过大会浪费内存

- **loadFactor**:
  - 默认值 `1` 表示当元素数量达到容量时才扩容
  - 调大可以节省内存,调小可以减少哈希冲突

- **concurrency**:
  - 设置为预估的并发更新线程数
  - 过小会导致锁竞争,影响并发性能
  - 过大会浪费内存 (每个段都有独立的锁)

**使用场景:**

- **单机应用**: 启用内存注册表,禁用 Redis
- **开发环境**: 使用内存注册表,快速启动无外部依赖
- **高并发单机应用**: 调整 `concurrency` 参数优化性能

**示例:**
```yaml
imaping:
  token:
        registry:
          redis:
            enabled: false  # 禁用 Redis,使用内存存储
          inMemory:
            cache: true
            initialCapacity: 5000     # 预估 5000 个 Token
            loadFactor: 1
            concurrency: 50           # 50 个并发线程
```

### 3.3 Redis 注册表配置

Redis 注册表使用 Redis 存储 Token,支持持久化和集群共享。

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.registry.redis.enabled` | `boolean` | `true` | 是否启用 Redis 注册表。启用后自动注册 `RedisTokenRegistry` Bean | `true` |

**配置说明:**

- **enabled**:
  - `true`: 启用 Redis 注册表 (`RedisTokenRegistry`),Token 存储在 Redis 中
  - `false`: 禁用 Redis 注册表,使用内存注册表 (`DefaultTokenRegistry` 或 `CachingTokenRegistry`)
  - 启用 Redis 后,内存注册表的配置将被忽略

**Redis 连接配置:**

Redis 注册表依赖 Spring Data Redis,需要配置 Redis 连接信息:

```yaml
spring:
  data:
    redis:
      host: localhost
      port: 6379
      password: your_password
      database: 0
      lettuce:
        pool:
          max-active: 20     # 最大连接数
          max-idle: 10       # 最大空闲连接
          min-idle: 5        # 最小空闲连接
          max-wait: 2000ms   # 获取连接的最大等待时间
```

**Redis Key 格式:**

Token 在 Redis 中的 Key 格式为:
```
imaping.token:{tokenId}:{userId}
```

**TTL 自动过期:**

Redis 注册表会根据 Token 的过期策略自动设置 TTL,Token 过期后 Redis 会自动删除,无需定时清理器。

**使用场景:**

- **分布式应用**: 必须启用 Redis 注册表,实现多节点 Token 共享
- **生产环境**: 推荐使用 Redis,支持持久化和高可用
- **集群部署**: 使用 Redis Cluster 或 Redis Sentinel 实现高可用

**示例:**
```yaml
imaping:
  token:
        registry:
          redis:
            enabled: true  # 启用 Redis 注册表

spring:
  data:
    redis:
      host: redis-cluster.example.com
      port: 6379
      password: ${REDIS_PASSWORD}  # 从环境变量读取密码
```

### 3.4 数据库 (JDBC) 注册表配置

数据库注册表 (`imaping-token-jdbc-registry`) 使用 MyBatis-Plus 将 Token 存储在关系型数据库,默认**关闭**,引入依赖不会改变既有存储行为。

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.registry.jdbc.enabled` | `boolean` | `false` | 是否启用数据库注册表。必须显式开启,且需要应用中存在 `DataSource` | `true` |
| `imaping.token.registry.jdbc.dialect` | `string` | `auto` | 数据库方言:`auto` 按 JDBC 元数据自动识别,也可显式指定 `postgresql` / `mariadb` / `mysql` | `postgresql` |
| `imaping.token.registry.jdbc.schema-initialization` | `enum` | `CREATE` | 建表策略:`CREATE` 表缺失时按方言建表,`VALIDATE` 只校验且表缺失即启动失败,`NONE` 完全不接触表结构 | `VALIDATE` |
| `imaping.token.registry.jdbc.batchSize` | `int` | `500` | 单批读取/删除行数,用于游标分批扫描与批量删除 | `1000` |
| `imaping.token.registry.jdbc.fullScanInterval` | `int` | `60` | 清理器每执行 N 次后做一次全量语义复核;`0` 表示不复核 | `10` |

**配置说明:**

- 表名固定为 `imaping_token`;建表脚本按方言区分,见模块内 `db/token-registry-postgresql.sql`、`db/token-registry-mariadb.sql` 与 `db/token-registry-mysql.sql`
- **多数据库**:已支持 PostgreSQL / MariaDB / MySQL;新增数据库只需在 `TokenRegistryDialect` 增加常量、补充建表脚本,必要时覆盖限量语法
- **是否需要建表由模块判断**:`schema-initialization=CREATE`(默认)时,启动阶段通过 `DatabaseMetaData` 检查 `imaping_token` 是否存在,缺失则按识别到的方言执行幂等建表脚本;已存在的表只做列与索引校验,不会修改已有结构
- 结构校验失败(缺列、`payload` 列过短、缺索引)只输出 `WARN` 并给出脚本位置,不会静默改表;需要变更既有表结构时,请重建表或手工执行 DDL
- 存储模型为“JSON 载荷 + 冗余索引列”:`payload` 保存完整 Token,`principal_id` / `session_flag` / `access_token_id` / `expiration_time` 用于索引筛选
- `access_token_id` 仅存于 refresh token 行,用于“踢出会话”时由 access token 反查并一并吊销 refresh token
- 所有时间列以 **UTC** 存储
- `imaping.token.registry.jdbc.enabled=true` 与 `imaping.token.registry.redis.enabled=true` **不能同时生效**,同时为 `true` 时启动直接失败
- 全量读取 (`stream()` / `getTokens()`) 按主键游标分批查询,不截断结果;分批大小由 `batchSize` 控制
- 清理器主流程按 `expiration_time` 索引批删,并按 `fullScanInterval` 周期性全量复核“非时间原因过期”的 Token
- 限量查询的 `LIMIT` 片段由方言提供,已覆盖 PostgreSQL / MariaDB / MySQL;未识别方言时回退为通用 `LIMIT` 并告警一次
- 未纳入方言枚举的数据库(如 H2、Oracle、SQL Server)当前不提供建表脚本:请显式设置 `dialect` 为兼容取值并自行建表,或将 `schema-initialization` 设为 `NONE`

**示例:**
```yaml
imaping:
  token:
    registry:
      redis:
        enabled: false          # 必须显式关闭 Redis 注册表
      jdbc:
        enabled: true
        dialect: auto            # 或显式指定 postgresql / mariadb / mysql
        schema-initialization: CREATE   # 表缺失时自动建表
        batchSize: 1000
        fullScanInterval: 10

spring:
  datasource:
    url: jdbc:postgresql://pg.example.com:5432/sso
    username: ${DB_USERNAME}
    password: ${DB_PASSWORD}
```

驱动依赖(二选一,由使用方自行引入):
```xml
<!-- PostgreSQL -->
<dependency>
    <groupId>org.postgresql</groupId>
    <artifactId>postgresql</artifactId>
</dependency>

<!-- MariaDB -->
<dependency>
    <groupId>org.mariadb.jdbc</groupId>
    <artifactId>mariadb-java-client</artifactId>
</dependency>
```

**使用场景:**

- **不希望引入 Redis**: 数据库已是既有中间件,可直接承载会话
- **需要与会务数据同事务**: 例如改密码、封号时同时吊销 Token
- **需要审计与 SQL 查询**: 在线会话、历史登录可以直接查询数据库

**性能注意:**

- 鉴权链路在每次请求都会按主键查询/更新 Token,数据库连接池与 IO 将成为瓶颈
- 若每次请求都更新 `lastTimeUsed`,写放大明显,建议评估后在调用侧降低刷新频率
- 高并发网关场景推荐仍以 Redis 为主存储,数据库仅做审计镜像

### 3.5 并发会话控制配置

并发会话控制用于限制同一账号在同一时刻允许存在的 Token 会话数量。该能力在 `TokenRegistry.addToken(...)` 写入前执行,属于框架级能力,不需要业务侧单独调用额外服务。

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.registry.concurrentSessions.enabled` | `boolean` | `false` | 是否启用同账号并发会话控制 | `true` |
| `imaping.token.registry.concurrentSessions.maxSessions` | `int` | `1` | 同一账号允许同时在线的最大会话数 | `1` |
| `imaping.token.registry.concurrentSessions.overflowStrategy` | `enum` | `INVALIDATE_OLDEST` | 超限处理策略: `INVALIDATE_OLDEST` 或 `DENY_NEW_LOGIN` | `DENY_NEW_LOGIN` |
| `imaping.token.registry.concurrentSessions.enabledTokenTypes` | `List<String>` | `[TimeoutAccessToken]` | 需要启用并发控制的 Token 类型列表 | `[TimeoutAccessToken]` |

**配置说明:**

- **enabled**:
  - `true`: 启用并发会话控制
  - `false`: 不限制同账号在线会话数

- **maxSessions**:
  - 设置为 `1` 时表示单账号单登
  - 大于 `1` 时表示允许同账号同时在线若干处
  - 小于 `1` 会被视为非法配置并在写入 Token 时抛出异常

- **overflowStrategy**:
  - `INVALIDATE_OLDEST`: 删除当前账号最早创建的旧会话（含过期会话残留的孤儿 RefreshToken）并级联吊销关联 RefreshToken,为新登录让位
  - `DENY_NEW_LOGIN`: 当未过期的活跃会话数已达上限时拒绝本次新登录;若活跃会话数未达上限但存在旧会话过期后残留的孤儿 RefreshToken,则允许重新密码登录并清理超额的孤儿 RefreshToken,避免用户被长期锁在登录页外,同时防止旧设备凭残留 RefreshToken 静默复活

- **enabledTokenTypes**:
  - 支持简单类名、完整类名,也支持按接口或父类匹配,仅作用于会话/访问令牌类型
  - 默认仅 `TimeoutAccessToken` 生效
  - `HardTimeoutToken` 默认不受影响,除非显式加入该列表
  - `RefreshToken` 会被自动排除,不会作为独立会话参与计数,而是随其关联会话联动吊销与清理

**多实例说明:**

- 单机内存注册表下,并发控制只能保证当前 JVM 内有效
- 多实例部署下,必须同时启用 Redis 注册表和 `core.enableLocking=true`,这样才会通过 `RedisLockRegistry` 以分布式锁方式保证全局一致性

**示例:**
```yaml
imaping:
  token:
        registry:
          redis:
            enabled: true
          core:
            enableLocking: true
          concurrentSessions:
            enabled: true
            maxSessions: 1
            overflowStrategy: INVALIDATE_OLDEST
            enabledTokenTypes:
              - TimeoutAccessToken
```

### 3.6 注册表清理器配置

注册表清理器 (TokenRegistryCleaner) 负责定期清理过期的 Token。

**注意**:
- 使用 **Redis 注册表** 时,无需配置清理器 (Redis TTL 自动过期)
- 使用 **内存注册表且 `cache=true`** 时,无需配置清理器 (Caffeine 自动清理)
- 使用 **内存注册表且 `cache=false`** 时,需要配置清理器

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.registry.cleaner.schedule.enabled` | `boolean` | `true` | 是否启用清理器定时任务 | `true` |
| `imaping.token.registry.cleaner.schedule.startDelay` | `String` (Duration) | `"PT10S"` | 启动延迟时间 (ISO-8601 格式)。应用启动后延迟多久开始第一次清理 | `"PT30S"` |
| `imaping.token.registry.cleaner.schedule.repeatInterval` | `String` (Duration) | `"PT1M"` | 清理间隔时间 (ISO-8601 格式)。每隔多久执行一次清理 | `"PT5M"` |
| `imaping.token.registry.cleaner.schedule.enabledOnHost` | `String` (Regex) | `".*"` | 主机名匹配模式 (正则表达式)。只有匹配的主机才会执行清理,用于集群环境下指定清理节点 | `"node-1"` |

**Duration 格式说明 (ISO-8601):**

| 示例 | 含义 |
|------|------|
| `PT10S` | 10 秒 |
| `PT1M` | 1 分钟 |
| `PT5M` | 5 分钟 |
| `PT1H` | 1 小时 |
| `PT2H30M` | 2 小时 30 分钟 |

**配置说明:**

- **enabled**:
  - `true`: 启用清理器,定时清理过期 Token
  - `false`: 禁用清理器,适用于使用 Redis 或 Caffeine 缓存的场景

- **startDelay**:
  - 应用启动后延迟一段时间再开始清理,避免启动时的性能开销
  - 建议设置为 10-30 秒

- **repeatInterval**:
  - 清理的频率,根据 Token 的过期时间和业务量调整
  - 过于频繁会增加 CPU 开销,过于稀疏会导致内存占用增加
  - 建议设置为 1-5 分钟

- **enabledOnHost**:
  - 集群环境下,可以指定只有某个节点执行清理,避免重复清理
  - 使用正则表达式匹配主机名
  - 默认 `".*"` 表示所有节点都执行清理

**使用场景:**

- **内存注册表 (cache=false)**: 必须启用清理器
- **Redis 注册表**: 无需启用清理器 (禁用即可)
- **Caffeine 缓存 (cache=true)**: 无需启用清理器 (禁用即可)
- **集群环境**: 使用 `enabledOnHost` 指定清理节点

**示例:**
```yaml
# 场景 1: 内存注册表 + 定时清理
imaping:
  token:
        registry:
          redis:
            enabled: false
          inMemory:
            cache: false  # 禁用 Caffeine 缓存
          cleaner:
            schedule:
              enabled: true
              startDelay: PT30S
              repeatInterval: PT5M

# 场景 2: Redis 注册表 (无需清理器)
imaping:
  token:
        registry:
          redis:
            enabled: true
          cleaner:
            schedule:
              enabled: false  # 禁用清理器

# 场景 3: Caffeine 缓存 (无需清理器)
imaping:
  token:
        registry:
          redis:
            enabled: false
          inMemory:
            cache: true  # 启用 Caffeine 缓存
          cleaner:
            schedule:
              enabled: false  # 禁用清理器

# 场景 4: 集群环境指定清理节点
imaping:
  token:
        registry:
          redis:
            enabled: false
          inMemory:
            cache: false
          cleaner:
            schedule:
              enabled: true
              enabledOnHost: "app-node-1"  # 只有 app-node-1 执行清理
```

---

## 4. 访问令牌配置

访问令牌 (AccessToken) 相关配置。

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.accessToken.timeToKillInSeconds` | `String` (Duration) | `"PT2H"` | Token 过期时间 (ISO-8601 格式)。Token 创建后多久过期 | `"PT4H"` |
| `imaping.token.accessToken.createAsJwt` | `boolean` | `false` | 是否将 AccessToken 编码为 JWT 字符串 | `true` |
| `imaping.token.accessToken.usageWriteInterval` | `Duration` | `30s` (ISO-8601 `PT30S`) | 资源鉴权时写回 Token 使用状态的最小间隔;`PT0S` 表示每次鉴权都写回 | `PT5M` |
| `imaping.token.accessToken.jwt.issuer` | `String` | `"imaping-token"` | JWT `iss` 声明 | `"my-auth-server"` |
| `imaping.token.accessToken.jwt.audience` | `String` | `"imaping-token-resource"` | JWT `aud` 声明 | `"my-api"` |
| `imaping.token.accessToken.jwt.secret` | `String` | 内置开发密钥 | HS256 签名密钥,生产环境必须覆盖 | `"replace-with-strong-secret"` |
| `imaping.token.accessToken.jwt.allowedClockSkewSeconds` | `long` | `30` | JWT 校验时允许的时钟偏移秒数 | `60` |

**配置说明:**

- **timeToKillInSeconds**:
  - Token 的生存时间 (TTL)
  - 对于 `TimeoutAccessToken` (自动续期 Token),每次使用都会刷新过期时间
  - 对于 `HardTimeoutToken` (固定时间 Token),从创建时间开始计算,不会刷新
  - 使用 ISO-8601 Duration 格式 (如 `PT2H` 表示 2 小时)

- **createAsJwt**:
  - `false`: AccessToken 直接使用注册表中的 tokenId
  - `true`: AccessToken 返回为签名后的 JWT 字符串
  - 当前实现会保留服务端注册表记录,用于注销、会话管理和 refresh token 续签
  - JWT 模式下客户端看到的是 JWT,服务端内部仍以注册表 tokenId 作为会话主键

- **usageWriteInterval**:
  - 资源服务每次校验 AccessToken 都会更新使用次数与最后使用时间;该配置控制写回注册表的最小间隔,避免“每请求一次写”
  - 内存/Redis 下影响很小,但数据库注册表下写放大明显,建议保持默认 `30s` 或更大
  - 代价: `TimeoutAccessToken` 的滑动过期判定最多延后一个间隔

- **jwt.\***:
  - `issuer` / `audience`: 用于生成和校验标准 JWT 声明
  - `secret`: HS256 对称签名密钥,生产环境必须替换默认值
  - `allowedClockSkewSeconds`: 校验 `exp` 时允许的时钟漂移
  - 当 `createAsJwt=true` 时,如果仍使用默认开发密钥或密钥长度不足 32 字节,应用会在启动时直接失败

**使用场景:**

- **短期 Token (1-4 小时)**: 适用于 Web 应用,平衡安全性和用户体验
- **长期 Token (24 小时+)**: 适用于移动应用或桌面应用
- **极短期 Token (15-30 分钟)**: 适用于高安全性要求的场景

**示例:**
```yaml
# 场景 1: Web 应用 (2 小时)
imaping:
  token:
        accessToken:
          timeToKillInSeconds: PT2H

# 场景 2: 移动应用 (7 天)
imaping:
  token:
        accessToken:
          timeToKillInSeconds: PT168H  # 7 * 24 = 168 小时

# 场景 3: 高安全性场景 (30 分钟)
imaping:
  token:
        accessToken:
          timeToKillInSeconds: PT30M

# 场景 4: JWT AccessToken
imaping:
  token:
        accessToken:
          createAsJwt: true
          jwt:
            issuer: my-auth-server
            audience: my-api
            secret: replace-with-strong-secret
```

---

## 5. Refresh Token 配置

Refresh Token 用于续签 AccessToken。当前实现默认启用,并在刷新时轮换旧 RefreshToken。

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.refreshToken.enabled` | `boolean` | `true` | 是否启用 RefreshToken 机制 | `true` |
| `imaping.token.refreshToken.issueMode` | `Enum` | `"ALWAYS"` | 签发模式:`ALWAYS`（所有会话签发）或 `JWT_ONLY`（仅 JWT 固定有效期模式签发） | `"JWT_ONLY"` |
| `imaping.token.refreshToken.timeToKillInSeconds` | `String` (Duration) | `"P30D"` | 单次签发的 RefreshToken 固定有效期 | `"P14D"` |
| `imaping.token.refreshToken.absoluteTimeToLiveInSeconds` | `String` (Duration) | `null`（不限制） | 同一登录轮换链的绝对最大有效期上限,防止无限续期 | `"P30D"` |
| `imaping.token.refreshToken.cookieName` | `String` | `"refresh_token"` | RefreshToken Cookie 名称 | `"admin_refresh_token"` |
| `imaping.token.refreshToken.cookie.httpOnly` | `boolean` | `true` | 是否启用 HttpOnly | `true` |
| `imaping.token.refreshToken.cookie.secure` | `boolean` | `false` | 是否仅允许 HTTPS 发送 | `true` |
| `imaping.token.refreshToken.cookie.sameSite` | `String` | `"Strict"` | SameSite 策略 | `"Lax"` |
| `imaping.token.refreshToken.cookie.path` | `String` | `"/"` | Cookie 生效路径,生产建议缩小到刷新接口前缀 | `"/auth"` |

**配置说明:**

- **enabled / issueMode**:
  - `enabled=false`: 关闭 RefreshToken 机制,仅签发 AccessToken
  - `issueMode=ALWAYS`（默认）: 无论普通滑动会话还是 JWT 模式,通过 `TokenRefreshService.issue()` 均签发 RefreshToken
  - `issueMode=JWT_ONLY`: 仅在 `imaping.token.accessToken.createAsJwt=true`（固定有效期 JWT）时签发 RefreshToken;普通滑动过期 `TimeoutAccessToken` 不额外颁发 RefreshToken

- **timeToKillInSeconds 与 absoluteTimeToLiveInSeconds**:
  - 两者均遵循统一时长解析语义:支持 ISO-8601（如 `P30D`）与秒数;`"0"` / `"NEVER"` 表示 0 秒（立即过期）;`"-1"` / `"INFINITE"` 表示近似无限（上限 `Integer.MAX_VALUE` 秒,约 68 年）
  - `timeToKillInSeconds`: 单个 RefreshToken 的固定有效期,不会因为访问业务接口而滑动续期;每次 `/refresh` 会轮换签发新的 RefreshToken
  - `absoluteTimeToLiveInSeconds`: 默认为 `null`（留空 / `"-1"` / `"INFINITE"` 均表示不限制绝对上限,与旧版本行为一致）;配置为正数时长（如 `"P30D"`）后,轮换产生的新 RefreshToken 有效期会自动截断至不超过首次登录起的绝对上限,防止通过持续刷新无限延长会话

- **cookieName / cookie.\***:
  - RefreshToken 默认写入独立的 `HttpOnly` Cookie
  - 推荐生产环境开启 `secure=true`,将 `path` 缩小到认证/刷新接口路径前缀（如 `/auth` 或 `/refresh`）,并按业务域名配置 `domain`

**示例:**
```yaml
imaping:
  token:
    refreshToken:
      enabled: true
      issueMode: JWT_ONLY
      timeToKillInSeconds: P14D
      absoluteTimeToLiveInSeconds: P30D
      cookieName: refresh_token
      cookie:
        httpOnly: true
        secure: true
        sameSite: Strict
        path: /auth
```

---

## 6. 调度配置

调度配置 (SchedulingProperties) 用于控制定时任务的执行,目前主要用于清理器。

**注意**: 此配置继承自清理器配置,通常通过 `imaping.token.registry.cleaner.schedule.*` 配置。

| 配置项 | 类型 | 默认值 | 说明 | 示例 |
|--------|------|--------|------|------|
| `imaping.token.registry.cleaner.schedule.enabled` | `boolean` | `true` | 是否启用调度 | `true` |
| `imaping.token.registry.cleaner.schedule.startDelay` | `String` (Duration) | `"PT15S"` | 启动延迟 | `"PT30S"` |
| `imaping.token.registry.cleaner.schedule.repeatInterval` | `String` (Duration) | `"PT2M"` | 重复间隔 | `"PT5M"` |
| `imaping.token.registry.cleaner.schedule.enabledOnHost` | `String` (Regex) | `".*"` | 主机名匹配模式 | `"node-.*"` |

详细说明请参见 [3.6 注册表清理器配置](#36-注册表清理器配置)。

---

## 7. 配置场景示例

### 7.1 开发环境配置

**特点**: 单机部署、快速启动、无外部依赖、自动清理

```yaml
# application-dev.yml
spring:
  profiles:
    active: dev

imaping:
  token:
        # Token 基础配置
        accessTokenName: dev_access_token

    # 访问令牌配置
    accessToken:
      timeToKillInSeconds: PT4H  # 开发环境 Token 有效期 4 小时
      createAsJwt: false

    # 注册表配置
    registry:
      # 禁用 Redis,使用内存存储
      redis:
        enabled: false

      # 内存注册表配置
      inMemory:
        cache: true              # 启用 Caffeine 缓存,自动清理
        initialCapacity: 1000
        loadFactor: 1
        concurrency: 20

      # 核心配置
      core:
        enableLocking: false     # 单机环境无需分布式锁

      # 禁用清理器 (Caffeine 自动清理)
      cleaner:
        schedule:
          enabled: false

# 日志配置 (可选)
logging:
  level:
    imaping.token: DEBUG
```

### 7.2 生产环境配置

**特点**: Redis 存储、分布式锁、持久化、高可用

```yaml
# application-prod.yml
spring:
  profiles:
    active: prod

  # Redis 配置
  data:
    redis:
      host: redis-cluster.example.com
      port: 6379
      password: ${REDIS_PASSWORD}     # 从环境变量读取
      database: 0
      timeout: 3000ms
      lettuce:
        pool:
          max-active: 20              # 最大连接数
          max-idle: 10                # 最大空闲连接
          min-idle: 5                 # 最小空闲连接
          max-wait: 2000ms            # 获取连接的最大等待时间
        shutdown-timeout: 100ms

imaping:
  token:
        # Token 基础配置
        accessTokenName: access_token

    # 访问令牌配置
    accessToken:
      timeToKillInSeconds: PT2H       # 生产环境 Token 有效期 2 小时
      createAsJwt: false

    # 注册表配置
    registry:
      # 启用 Redis 注册表
      redis:
        enabled: true

      # 核心配置
      core:
        enableLocking: true           # 启用分布式锁

      # 禁用清理器 (Redis TTL 自动过期)
      cleaner:
        schedule:
          enabled: false

# 日志配置
logging:
  level:
    imaping.token: INFO
```

### 7.3 集群部署配置

**特点**: Redis Cluster、多节点、指定清理节点

```yaml
# application-cluster.yml
spring:
  profiles:
    active: cluster

  # Redis Cluster 配置
  data:
    redis:
      cluster:
        nodes:
          - redis-node-1.example.com:6379
          - redis-node-2.example.com:6379
          - redis-node-3.example.com:6379
          - redis-node-4.example.com:6379
          - redis-node-5.example.com:6379
          - redis-node-6.example.com:6379
        max-redirects: 3
      password: ${REDIS_PASSWORD}
      timeout: 5000ms
      lettuce:
        pool:
          max-active: 50              # 集群环境增加连接数
          max-idle: 20
          min-idle: 10
          max-wait: 3000ms

imaping:
  token:
        # Token 基础配置
        accessTokenName: access_token

    # 访问令牌配置
    accessToken:
      timeToKillInSeconds: PT2H
      createAsJwt: false

    # 注册表配置
    registry:
      # 启用 Redis 注册表
      redis:
        enabled: true

      # 核心配置
      core:
        enableLocking: true           # 启用分布式锁

      # 禁用清理器 (Redis TTL 自动过期)
      cleaner:
        schedule:
          enabled: false

# 日志配置
logging:
  level:
    imaping.token: INFO
    io.github.imaping.token.api.registry: DEBUG  # 注册表操作日志
```

### 7.4 性能优化配置

**特点**: 调优 Redis 连接池、调整并发参数、优化过期时间

```yaml
# application-performance.yml
spring:
  profiles:
    active: performance

  # Redis 性能优化配置
  data:
    redis:
      host: redis.example.com
      port: 6379
      password: ${REDIS_PASSWORD}
      database: 0
      timeout: 2000ms               # 缩短超时时间
      lettuce:
        pool:
          max-active: 100           # 高并发场景增加最大连接数
          max-idle: 50              # 增加空闲连接数,减少创建连接开销
          min-idle: 20              # 增加最小空闲连接,保持连接池活跃
          max-wait: 1000ms          # 缩短等待时间,快速失败
        shutdown-timeout: 100ms

imaping:
  token:
        # Token 基础配置
        accessTokenName: access_token

    # 访问令牌配置
    accessToken:
      timeToKillInSeconds: PT1H     # 缩短 Token 有效期,减少 Redis 存储压力
      createAsJwt: false

    # 注册表配置
    registry:
      # 启用 Redis 注册表
      redis:
        enabled: true

      # 核心配置
      core:
        enableLocking: true

      # 禁用清理器
      cleaner:
        schedule:
          enabled: false

# JVM 性能优化 (可选,启动参数配置)
# -Xmx2g -Xms2g -XX:+UseG1GC -XX:MaxGCPauseMillis=200

# 日志配置 (减少日志输出)
logging:
  level:
    imaping.token: WARN
```

---

## 附录: 完整配置项列表

| 配置项 | 类型 | 默认值 | 说明 |
|--------|------|--------|------|
| `imaping.token.accessTokenName` | `String` | `"access_token"` | Token 名称 |
| `imaping.token.accessToken.timeToKillInSeconds` | `String` (Duration) | `"PT2H"` | Token 过期时间 |
| `imaping.token.accessToken.createAsJwt` | `boolean` | `false` | 是否创建为 JWT (未实现) |
| `imaping.token.registry.core.enableLocking` | `boolean` | `true` | 是否启用分布式锁 |
| `imaping.token.registry.inMemory.cache` | `boolean` | `true` | 是否启用 Caffeine 缓存 |
| `imaping.token.registry.inMemory.initialCapacity` | `int` | `1000` | 内存存储初始容量 |
| `imaping.token.registry.inMemory.loadFactor` | `int` | `1` | 负载因子 |
| `imaping.token.registry.inMemory.concurrency` | `int` | `20` | 并发级别 |
| `imaping.token.registry.redis.enabled` | `boolean` | `true` | 是否启用 Redis 注册表 |
| `imaping.token.registry.cleaner.schedule.enabled` | `boolean` | `true` | 是否启用清理器 |
| `imaping.token.registry.cleaner.schedule.startDelay` | `String` (Duration) | `"PT10S"` | 启动延迟 |
| `imaping.token.registry.cleaner.schedule.repeatInterval` | `String` (Duration) | `"PT1M"` | 清理间隔 |
| `imaping.token.registry.cleaner.schedule.enabledOnHost` | `String` (Regex) | `".*"` | 主机名匹配模式 |

---

**维护责任**: 架构团队
**更新频率**: 配置项变更时更新
**审核流程**: 技术委员会批准

**相关文档**:
- [架构文档](architecture.md)
- [API 使用指南](api-guide.md)
- [快速开始](quick-start.md)




