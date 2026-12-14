package io.github.imaping.token.configuration.model.token;

/**
 * Refresh Token 签发模式。
 */
public enum RefreshTokenIssueMode {

    /**
     * 所有通过 {@code TokenRefreshService} 签发的访问令牌均同时颁发 Refresh Token。
     */
    ALWAYS,

    /**
     * 仅在 JWT 模式（{@code imaping.token.accessToken.createAsJwt=true}，访问令牌为固定有效期）下颁发 Refresh Token；
     * 普通滑动过期的 {@code TimeoutAccessToken} 不额外颁发 Refresh Token。
     */
    JWT_ONLY
}
