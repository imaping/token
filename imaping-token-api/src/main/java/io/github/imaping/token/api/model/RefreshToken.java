package io.github.imaping.token.api.model;

import io.github.imaping.token.api.authentication.AuthenticationAwareToken;

import java.time.ZonedDateTime;

/**
 * 用于续签 access token 的固定时长令牌。
 */
public interface RefreshToken extends AuthenticationAwareToken {
    String PREFIX = "RT";

    /**
     * 当前 refresh token 关联的 access token 标识。
     */
    String getAccessTokenId();

    /**
     * 所属登录会话（轮换链）的绝对过期时间上限；为 {@code null} 表示未配置绝对上限。
     */
    default ZonedDateTime getAbsoluteExpirationTime() {
        return null;
    }
}
