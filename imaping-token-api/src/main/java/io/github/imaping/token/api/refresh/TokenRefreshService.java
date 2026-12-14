package io.github.imaping.token.api.refresh;

import io.github.imaping.token.api.authentication.Authentication;

public interface TokenRefreshService {
    String BEAN_NAME = "tokenRefreshService";

    boolean isEnabled();

    TokenGrant issue(Authentication<?> authentication) throws Exception;

    TokenGrant refresh(String refreshTokenId) throws Exception;

    long revokeGrant(String refreshTokenId) throws Exception;

    /**
     * 按 access token 标识吊销本次授权（同时删除该 access token 及其关联的 refresh token）。
     */
    default long revokeByAccessToken(final String accessTokenId) throws Exception {
        return 0;
    }

    /**
     * 按主体标识吊销该用户的全部会话与 refresh token（包含 access token 已过期但 refresh token 仍存活的残留授权）。
     */
    default long revokeAllGrantsFor(final String principalId) throws Exception {
        return 0;
    }
}
