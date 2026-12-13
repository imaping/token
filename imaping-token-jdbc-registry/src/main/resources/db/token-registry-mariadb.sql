-- =====================================================================
-- imaping-token 数据库注册表建表脚本 (MariaDB 10.4+)
--
-- 说明:
--   1. 所有时间列以 UTC 存储,与 JdbcTokenRegistry 的时间换算保持一致.
--   2. payload 列保存 Token 的 JSON 序列化结果,不再拆分业务字段;
--      principal_id / session_flag / access_token_id / expiration_time 仅用于索引筛选.
--   3. 脚本整体幂等:索引内联在 CREATE TABLE 中,不依赖 CREATE INDEX IF NOT EXISTS,
--      因此可被 JdbcTokenSchemaInitializer 在每次启动时安全执行.
--   4. 清理器依赖 idx_imaping_token_expiration,请勿删除该索引.
--   5. 索引列长度需满足 InnoDB 3072 字节上限(utf8mb4 下约 768 字符),
--      因此 id / principal_id / access_token_id 统一为 VARCHAR(255).
-- =====================================================================

CREATE TABLE IF NOT EXISTS imaping_token
(
    id              VARCHAR(255) COLLATE utf8mb4_bin NOT NULL COMMENT 'Token 主键',
    token_type      VARCHAR(255)                     NOT NULL COMMENT 'Token 实现类全限定名',
    principal_id    VARCHAR(255) COLLATE utf8mb4_bin          DEFAULT NULL COMMENT '令牌主体标识',
    creation_time   DATETIME(6)                      NOT NULL COMMENT '创建时间 (UTC)',
    expiration_time DATETIME(6)                               DEFAULT NULL COMMENT '过期时间 (UTC),空表示无时间上限',
    last_used_time  DATETIME(6)                               DEFAULT NULL COMMENT '最后使用时间 (UTC)',
    session_flag    TINYINT                          NOT NULL DEFAULT 0 COMMENT '1 表示会话类 Token',
    access_token_id VARCHAR(255) COLLATE utf8mb4_bin          DEFAULT NULL COMMENT '关联的 access token 标识 (仅 refresh token)',
    payload         LONGTEXT                         NOT NULL COMMENT 'Token JSON 载荷',
    PRIMARY KEY (id),
    KEY idx_imaping_token_principal (principal_id, session_flag, expiration_time),
    KEY idx_imaping_token_access (access_token_id),
    KEY idx_imaping_token_expiration (expiration_time)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci COMMENT ='imaping-token 数据库注册表';
