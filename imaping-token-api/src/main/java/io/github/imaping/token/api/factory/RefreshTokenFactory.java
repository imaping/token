package io.github.imaping.token.api.factory;

import io.github.imaping.token.api.authentication.Authentication;
import io.github.imaping.token.api.model.RefreshToken;

import java.time.ZonedDateTime;

public interface RefreshTokenFactory extends TokenFactory {

    RefreshToken create(Authentication<?> authentication, String accessTokenId);

    /**
     * 创建 Refresh Token，并继承或初始化绝对过期时间上限。
     *
     * @param authentication         认证主体信息
     * @param accessTokenId          关联的 access token 标识
     * @param absoluteExpirationTime 继承的绝对过期时间上限；首次签发时为 {@code null}
     * @return 新创建的 RefreshToken
     */
    default RefreshToken create(final Authentication<?> authentication,
                                final String accessTokenId,
                                final ZonedDateTime absoluteExpirationTime) {
        return create(authentication, accessTokenId);
    }
}
