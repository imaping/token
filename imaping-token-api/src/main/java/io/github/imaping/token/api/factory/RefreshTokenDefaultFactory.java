package io.github.imaping.token.api.factory;

import io.github.imaping.token.api.authentication.Authentication;
import io.github.imaping.token.api.expiration.HardTimeoutExpirationPolicy;
import io.github.imaping.token.api.expiration.builder.ExpirationPolicyBuilder;
import io.github.imaping.token.api.generator.UniqueTokenIdGenerator;
import io.github.imaping.token.api.model.DefaultRefreshToken;
import io.github.imaping.token.api.model.RefreshToken;
import io.github.imaping.token.api.model.Token;
import io.github.imaping.token.configuration.IMapingTokenConfigurationProperties;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;

/**
 * 默认的 refresh token 工厂。
 */
public class RefreshTokenDefaultFactory implements RefreshTokenFactory {

    private final UniqueTokenIdGenerator idGenerator;
    private final IMapingTokenConfigurationProperties properties;
    private final Clock clock;

    public RefreshTokenDefaultFactory(final UniqueTokenIdGenerator idGenerator,
                                      final IMapingTokenConfigurationProperties properties) {
        this(idGenerator, properties, Clock.systemUTC());
    }

    public RefreshTokenDefaultFactory(final UniqueTokenIdGenerator idGenerator,
                                      final IMapingTokenConfigurationProperties properties,
                                      final Clock clock) {
        this.idGenerator = idGenerator;
        this.properties = properties;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Override
    public RefreshToken create(final Authentication<?> authentication, final String accessTokenId) {
        return create(authentication, accessTokenId, null);
    }

    @Override
    public RefreshToken create(final Authentication<?> authentication,
                               final String accessTokenId,
                               final ZonedDateTime inheritedAbsoluteExpirationTime) {
        final long configuredTtlSeconds = Math.max(
                ExpirationPolicyBuilder.parseDuration(properties.getRefreshToken().getTimeToKillInSeconds()).getSeconds(),
                0L
        );
        final ZonedDateTime now = ZonedDateTime.now(this.clock);
        final ZonedDateTime resolvedAbsoluteExpiration = resolveAbsoluteExpirationTime(
                now,
                inheritedAbsoluteExpirationTime
        );
        final long effectiveTtlSeconds = resolveEffectiveTtlSeconds(now, configuredTtlSeconds, resolvedAbsoluteExpiration);
        final HardTimeoutExpirationPolicy expirationPolicy = new HardTimeoutExpirationPolicy(effectiveTtlSeconds);
        expirationPolicy.setClock(this.clock);
        final DefaultRefreshToken refreshToken = new DefaultRefreshToken(
                idGenerator.getNewTokenId(RefreshToken.PREFIX),
                expirationPolicy,
                authentication,
                accessTokenId,
                resolvedAbsoluteExpiration
        );
        if (effectiveTtlSeconds <= 0) {
            refreshToken.markTokenExpired();
        }
        return refreshToken;
    }

    @Override
    public Class<? extends Token> getTokenType() {
        return RefreshToken.class;
    }

    private ZonedDateTime resolveAbsoluteExpirationTime(final ZonedDateTime now,
                                                        final ZonedDateTime inheritedAbsoluteExpirationTime) {
        if (inheritedAbsoluteExpirationTime != null) {
            return inheritedAbsoluteExpirationTime;
        }
        final String configured = properties.getRefreshToken().getAbsoluteTimeToLiveInSeconds();
        if (!StringUtils.hasText(configured)) {
            return null;
        }
        final String trimmed = configured.trim();
        if ("-1".equalsIgnoreCase(trimmed) || "INFINITE".equalsIgnoreCase(trimmed)) {
            return null;
        }
        final Duration absoluteDuration = ExpirationPolicyBuilder.parseDuration(trimmed);
        return absoluteDuration.isZero() || absoluteDuration.isNegative()
                ? now
                : now.plusSeconds(absoluteDuration.getSeconds());
    }

    private long resolveEffectiveTtlSeconds(final ZonedDateTime now,
                                            final long configuredTtlSeconds,
                                            final ZonedDateTime absoluteExpirationTime) {
        if (absoluteExpirationTime == null) {
            return configuredTtlSeconds;
        }
        final Duration remaining = Duration.between(now, absoluteExpirationTime);
        if (remaining.isZero() || remaining.isNegative()) {
            return 0L;
        }
        if (configuredTtlSeconds <= 0) {
            return 0L;
        }
        final long remainingSeconds = Math.max(1L, remaining.getSeconds());
        return Math.min(configuredTtlSeconds, remainingSeconds);
    }
}
