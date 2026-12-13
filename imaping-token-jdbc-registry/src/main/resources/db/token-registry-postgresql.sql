-- =====================================================================
-- imaping-token 数据库注册表建表脚本 (PostgreSQL 12+)
--
-- 说明:
--   1. 所有时间列以 UTC 存储,与 JdbcTokenRegistry 的时间换算保持一致.
--   2. payload 列保存 Token 的 JSON 序列化结果,不再拆分业务字段;
--      principal_id / session_flag / access_token_id / expiration_time 仅用于索引筛选.
--   3. 脚本整体幂等:JdbcTokenSchemaInitializer 在表缺失时执行本脚本,
--      已存在的表只做结构校验,不会被修改.
--   4. 清理器依赖 idx_imaping_token_expiration,请勿删除该索引.
--   5. session_flag 使用 INTEGER 与实体中的 Integer 字段对齐(避免 int4 到 int2 的隐式转换).
-- =====================================================================

CREATE TABLE IF NOT EXISTS imaping_token
(
    id              VARCHAR(255) PRIMARY KEY,
    token_type      VARCHAR(255) NOT NULL,
    principal_id    VARCHAR(255),
    creation_time   TIMESTAMP    NOT NULL,
    expiration_time TIMESTAMP,
    last_used_time  TIMESTAMP,
    session_flag    INTEGER      NOT NULL DEFAULT 0,
    access_token_id VARCHAR(255),
    payload         TEXT         NOT NULL
);

COMMENT ON TABLE imaping_token IS 'imaping-token 数据库注册表';
COMMENT ON COLUMN imaping_token.id IS 'Token 主键';
COMMENT ON COLUMN imaping_token.token_type IS 'Token 实现类全限定名';
COMMENT ON COLUMN imaping_token.principal_id IS '令牌主体标识';
COMMENT ON COLUMN imaping_token.creation_time IS '创建时间 (UTC)';
COMMENT ON COLUMN imaping_token.expiration_time IS '过期时间 (UTC),空表示无时间上限';
COMMENT ON COLUMN imaping_token.last_used_time IS '最后使用时间 (UTC)';
COMMENT ON COLUMN imaping_token.session_flag IS '1 表示会话类 Token';
COMMENT ON COLUMN imaping_token.access_token_id IS '关联的 access token 标识 (仅 refresh token)';
COMMENT ON COLUMN imaping_token.payload IS 'Token JSON 载荷';

CREATE INDEX IF NOT EXISTS idx_imaping_token_principal
    ON imaping_token (principal_id, session_flag, expiration_time);

CREATE INDEX IF NOT EXISTS idx_imaping_token_access
    ON imaping_token (access_token_id);

CREATE INDEX IF NOT EXISTS idx_imaping_token_expiration
    ON imaping_token (expiration_time);
