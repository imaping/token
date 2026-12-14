package io.github.imaping.token.configuration.model.token;

/**
 * 并发会话超限后的处理策略。
 */
public enum ConcurrentSessionOverflowStrategy {
    /**
     * 删除最早创建的旧会话，为新登录让位。
     */
    INVALIDATE_OLDEST,

    /**
     * 拒绝新的登录请求，保留现有活跃会话。
     *
     * <p>当未过期的活跃会话数已达上限时拒绝新登录；若活跃会话数未达上限但存在旧会话过期后残留的孤儿
     * Refresh Token，则允许重新登录并清理超额的孤儿 Refresh Token，避免用户被长期锁死在登录页外，
     * 同时防止旧设备凭残留 Refresh Token 静默复活。</p>
     */
    DENY_NEW_LOGIN
}

