package io.github.imaping.token.api.refresh;

import io.github.imaping.token.api.authentication.Authentication;
import io.github.imaping.token.api.exception.TokenAuthenticationException;
import io.github.imaping.token.api.exception.TokenError;
import io.github.imaping.token.api.factory.RefreshTokenFactory;
import io.github.imaping.token.api.factory.TimeoutTokenFactory;
import io.github.imaping.token.api.jwt.AccessTokenCodec;
import io.github.imaping.token.api.lock.LockRepository;
import io.github.imaping.token.api.model.RefreshToken;
import io.github.imaping.token.api.model.TimeoutAccessToken;
import io.github.imaping.token.api.model.Token;
import io.github.imaping.token.api.registry.TokenRegistry;
import io.github.imaping.token.configuration.IMapingTokenConfigurationProperties;
import io.github.imaping.token.configuration.model.token.RefreshTokenIssueMode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * 默认的 refresh token 续签服务。
 */
@Slf4j
public class DefaultTokenRefreshService implements TokenRefreshService {

    private static final String REFRESH_LOCK_PREFIX = "refresh-token:";

    private final TokenRegistry tokenRegistry;
    private final TimeoutTokenFactory timeoutTokenFactory;
    private final RefreshTokenFactory refreshTokenFactory;
    private final IMapingTokenConfigurationProperties properties;
    private final AccessTokenCodec accessTokenCodec;
    private final LockRepository lockRepository;
    private final TokenAuthenticationRefresher authenticationRefresher;

    public DefaultTokenRefreshService(final TokenRegistry tokenRegistry,
                                      final TimeoutTokenFactory timeoutTokenFactory,
                                      final RefreshTokenFactory refreshTokenFactory,
                                      final IMapingTokenConfigurationProperties properties,
                                      final AccessTokenCodec accessTokenCodec) {
        this(tokenRegistry, timeoutTokenFactory, refreshTokenFactory, properties, accessTokenCodec,
                LockRepository.asDefault(), TokenAuthenticationRefresher.identity());
    }

    public DefaultTokenRefreshService(final TokenRegistry tokenRegistry,
                                      final TimeoutTokenFactory timeoutTokenFactory,
                                      final RefreshTokenFactory refreshTokenFactory,
                                      final IMapingTokenConfigurationProperties properties,
                                      final AccessTokenCodec accessTokenCodec,
                                      final LockRepository lockRepository,
                                      final TokenAuthenticationRefresher authenticationRefresher) {
        this.tokenRegistry = tokenRegistry;
        this.timeoutTokenFactory = timeoutTokenFactory;
        this.refreshTokenFactory = refreshTokenFactory;
        this.properties = properties;
        this.accessTokenCodec = accessTokenCodec;
        this.lockRepository = lockRepository != null ? lockRepository : LockRepository.asDefault();
        this.authenticationRefresher = authenticationRefresher != null
                ? authenticationRefresher
                : TokenAuthenticationRefresher.identity();
    }

    @Override
    public boolean isEnabled() {
        if (!properties.getRefreshToken().isEnabled()) {
            return false;
        }
        final RefreshTokenIssueMode issueMode = properties.getRefreshToken().getIssueMode();
        if (issueMode == RefreshTokenIssueMode.JWT_ONLY) {
            return properties.getAccessToken().isCreateAsJwt();
        }
        return true;
    }

    @Override
    public TokenGrant issue(final Authentication<?> authentication) throws Exception {
        final TimeoutAccessToken accessToken = timeoutTokenFactory.create(authentication);
        final String encodedAccessToken = accessTokenCodec.encode(accessToken);

        RefreshToken refreshToken = null;
        if (isEnabled()) {
            final RefreshToken candidate = refreshTokenFactory.create(authentication, accessToken.getId(), null);
            if (!candidate.isExpired()) {
                refreshToken = candidate;
            }
        }

        tokenRegistry.addToken(accessToken);
        if (refreshToken != null) {
            try {
                tokenRegistry.addToken(refreshToken);
            } catch (final Exception ex) {
                rollbackQuietly(() -> tokenRegistry.deleteToken(accessToken.getId()), "rollback access token " + accessToken.getId());
                throw ex;
            }
        }
        return buildGrant(accessToken, refreshToken, encodedAccessToken);
    }

    @Override
    public TokenGrant refresh(final String refreshTokenId) throws Exception {
        if (!isEnabled()) {
            throw invalidRequest("Refresh token 功能未启用");
        }
        if (!StringUtils.hasText(refreshTokenId)) {
            throw invalidRequest("refreshToken 不能为空");
        }

        final String normalizedRefreshTokenId = refreshTokenId.trim();
        final AtomicReference<Exception> failureRef = new AtomicReference<>();
        final var result = lockRepository.execute(REFRESH_LOCK_PREFIX + normalizedRefreshTokenId, () -> {
            try {
                return doRefresh(normalizedRefreshTokenId);
            } catch (final Exception ex) {
                failureRef.set(ex);
                return null;
            }
        });
        if (failureRef.get() != null) {
            throw failureRef.get();
        }
        return result.orElseThrow(() -> invalidRequest("当前 Refresh token 正在刷新中，请稍后重试"));
    }

    private TokenGrant doRefresh(final String refreshTokenId) throws Exception {
        final Token storedToken = tokenRegistry.getToken(refreshTokenId);
        if (storedToken == null) {
            throw invalidToken("Refresh token 已失效");
        }
        if (!(storedToken instanceof RefreshToken refreshToken)) {
            // 非 RefreshToken 绝不能删除，防止误传或恶意传 AccessToken / HardTimeoutToken 导致合法令牌被销毁
            throw invalidToken("提供的令牌不是有效的 Refresh token");
        }
        if (refreshToken.isExpired()) {
            tokenRegistry.deleteToken(refreshToken.getId());
            throw invalidToken("Refresh token 已失效");
        }
        if (!StringUtils.hasText(refreshToken.getAccessTokenId())) {
            tokenRegistry.deleteToken(refreshToken.getId());
            throw invalidToken("Refresh token 缺少 access token 关联关系");
        }

        final Authentication<?> refreshedAuthentication = resolveRefreshedAuthentication(refreshToken);
        final TimeoutAccessToken newAccessToken = timeoutTokenFactory.create(refreshedAuthentication);
        final String encodedAccessToken = accessTokenCodec.encode(newAccessToken);
        final RefreshToken newRefreshToken = refreshTokenFactory.create(
                refreshedAuthentication,
                newAccessToken.getId(),
                refreshToken.getAbsoluteExpirationTime()
        );
        if (newRefreshToken.isExpired()) {
            revokePairQuietly(refreshToken.getId(), refreshToken.getAccessTokenId());
            throw invalidToken("Refresh token 已达到最大有效期上限");
        }

        final String oldAccessTokenId = refreshToken.getAccessTokenId();
        final Token oldAccessToken = tokenRegistry.getToken(oldAccessTokenId);

        // 先移除旧 access token 与旧 refresh token，释放当前会话占用的并发名额：
        // 避免 DENY_NEW_LOGIN 误拦合法续签，也避免旧 RT 在 addToken(newAccessToken) 瞬间被当作孤儿 RT 误踢其他在线设备；
        // 若后续持久化失败则尝试回滚恢复旧令牌对。
        if (oldAccessToken != null) {
            tokenRegistry.deleteToken(oldAccessTokenId);
        }
        try {
            tokenRegistry.deleteToken(refreshToken.getId());
        } catch (final Exception ex) {
            restoreTokenQuietly(oldAccessToken);
            throw ex;
        }

        try {
            tokenRegistry.addToken(newAccessToken);
        } catch (final Exception ex) {
            restoreTokenQuietly(oldAccessToken);
            restoreTokenQuietly(refreshToken);
            throw ex;
        }
        try {
            tokenRegistry.addToken(newRefreshToken);
        } catch (final Exception ex) {
            rollbackQuietly(() -> tokenRegistry.deleteToken(newAccessToken.getId()), "rollback new access token " + newAccessToken.getId());
            restoreTokenQuietly(oldAccessToken);
            restoreTokenQuietly(refreshToken);
            throw ex;
        }

        return buildGrant(newAccessToken, newRefreshToken, encodedAccessToken);
    }

    private Authentication<?> resolveRefreshedAuthentication(final RefreshToken refreshToken) throws Exception {
        final Authentication<?> refreshed;
        try {
            refreshed = authenticationRefresher.refresh(refreshToken.getAuthentication(), refreshToken);
        } catch (final TokenAuthenticationException ex) {
            // 仅在明确判定认证/账号失效时吊销令牌对；瞬时系统异常（如数据库抖动）保留原令牌以便重试
            revokePairQuietly(refreshToken.getId(), refreshToken.getAccessTokenId());
            throw ex;
        }
        if (refreshed == null) {
            revokePairQuietly(refreshToken.getId(), refreshToken.getAccessTokenId());
            throw invalidToken("Refresh token 关联用户已失效");
        }
        return refreshed;
    }

    @Override
    public long revokeGrant(final String refreshTokenId) throws Exception {
        if (!StringUtils.hasText(refreshTokenId)) {
            return 0;
        }
        final Token storedToken = tokenRegistry.getToken(refreshTokenId);
        if (!(storedToken instanceof RefreshToken refreshToken)) {
            return 0;
        }
        long deleted = tokenRegistry.deleteToken(refreshToken.getId());
        if (StringUtils.hasText(refreshToken.getAccessTokenId())) {
            deleted += tokenRegistry.deleteToken(refreshToken.getAccessTokenId());
        }
        return deleted;
    }

    @Override
    public long revokeByAccessToken(final String accessTokenId) throws Exception {
        if (!StringUtils.hasText(accessTokenId)) {
            return 0;
        }
        final Token storedToken = tokenRegistry.getToken(accessTokenId);
        if (storedToken != null && !(storedToken instanceof TimeoutAccessToken)) {
            // 非 AccessToken 绝不删除，防止误传 RefreshToken 或 HardTimeoutToken 导致错误吊销
            return 0;
        }
        long deleted = 0;
        if (storedToken != null) {
            deleted += tokenRegistry.deleteToken(storedToken);
        }
        deleted += tokenRegistry.deleteRefreshTokensFor(accessTokenId);
        return deleted;
    }

    @Override
    public long revokeAllGrantsFor(final String principalId) throws Exception {
        if (!StringUtils.hasText(principalId)) {
            return 0;
        }
        final List<String> sessionTokenIds;
        try (Stream<? extends Token> sessions = tokenRegistry.getSessionsFor(principalId)) {
            sessionTokenIds = sessions
                    .map(Token::getId)
                    .filter(Objects::nonNull)
                    .toList();
        }
        long deleted = 0;
        for (final String sessionTokenId : sessionTokenIds) {
            deleted += tokenRegistry.deleteToken(sessionTokenId);
            deleted += tokenRegistry.deleteRefreshTokensFor(sessionTokenId);
        }
        deleted += tokenRegistry.deleteRefreshTokensForPrincipal(principalId, null);
        return deleted;
    }

    private TokenGrant buildGrant(final TimeoutAccessToken accessToken,
                                  final RefreshToken refreshToken,
                                  final String accessTokenValue) {
        return TokenGrant.builder()
                .tokenType("Bearer")
                .accessToken(accessTokenValue)
                .accessTokenId(accessToken.getId())
                .accessTokenExpiresAt(resolveExpirationTime(accessToken))
                .refreshToken(refreshToken != null ? refreshToken.getId() : null)
                .refreshTokenExpiresAt(resolveExpirationTime(refreshToken))
                .build();
    }

    private ZonedDateTime resolveExpirationTime(final Token token) {
        if (token == null || token.getExpirationPolicy() == null) {
            return null;
        }
        final long timeToLive = token.getExpirationPolicy().getTimeToLive() == null ? 0 : token.getExpirationPolicy().getTimeToLive();
        final long timeToIdle = token.getExpirationPolicy().getTimeToIdle() == null ? 0 : token.getExpirationPolicy().getTimeToIdle();
        ZonedDateTime computed = null;
        if (timeToLive > 0 && timeToIdle > 0) {
            computed = token.getCreationTime().plusSeconds(timeToLive)
                    .isBefore(token.getLastTimeUsed().plusSeconds(timeToIdle))
                    ? token.getCreationTime().plusSeconds(timeToLive)
                    : token.getLastTimeUsed().plusSeconds(timeToIdle);
        } else if (timeToLive > 0) {
            computed = token.getCreationTime().plusSeconds(timeToLive);
        } else if (timeToIdle > 0) {
            computed = token.getLastTimeUsed().plusSeconds(timeToIdle);
        }
        if (token instanceof RefreshToken refreshToken && refreshToken.getAbsoluteExpirationTime() != null) {
            if (computed == null || refreshToken.getAbsoluteExpirationTime().isBefore(computed)) {
                return refreshToken.getAbsoluteExpirationTime();
            }
        }
        return computed;
    }

    private void revokePairQuietly(final String refreshTokenId, final String accessTokenId) {
        rollbackQuietly(() -> tokenRegistry.deleteToken(refreshTokenId), "revoke refresh token " + refreshTokenId);
        if (StringUtils.hasText(accessTokenId)) {
            rollbackQuietly(() -> tokenRegistry.deleteToken(accessTokenId), "revoke access token " + accessTokenId);
        }
    }

    private void restoreTokenQuietly(final Token token) {
        if (token == null || token.isExpired()) {
            return;
        }
        rollbackQuietly(() -> tokenRegistry.addToken(token), "restore token " + token.getId());
    }

    private void rollbackQuietly(final ThrowingRunnable action, final String description) {
        try {
            action.run();
        } catch (final Exception ex) {
            log.warn("Failed to {}", description, ex);
        }
    }

    private TokenAuthenticationException invalidRequest(final String message) {
        return new TokenAuthenticationException(new TokenError(TokenError.INVALID_REQUEST, HttpStatus.BAD_REQUEST, message));
    }

    private TokenAuthenticationException invalidToken(final String message) {
        return new TokenAuthenticationException(new TokenError(TokenError.INVALID_TOKEN, HttpStatus.UNAUTHORIZED, message));
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
