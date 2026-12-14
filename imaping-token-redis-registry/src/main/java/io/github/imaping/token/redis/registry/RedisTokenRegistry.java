package io.github.imaping.token.redis.registry;

import io.github.imaping.token.api.model.RefreshToken;
import io.github.imaping.token.api.model.TimeoutAccessToken;
import io.github.imaping.token.api.model.Token;
import io.github.imaping.token.api.registry.AbstractTokenRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import lombok.val;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@RequiredArgsConstructor
public class RedisTokenRegistry extends AbstractTokenRegistry {

    private static final long DEFAULT_SCAN_COUNT = 500L;
    private static final String TOKEN_DATA_PREFIX = "imaping.token:data:";
    private static final String TOKEN_DATA_PATTERN = TOKEN_DATA_PREFIX + '*';
    private static final String TOKEN_OWNER_INDEX_PREFIX = "imaping.token:index:token:";
    private static final String TOKEN_OWNER_INDEX_PATTERN = TOKEN_OWNER_INDEX_PREFIX + '*';
    private static final String PRINCIPAL_TOKENS_PREFIX = "imaping.token:principal:";
    private static final String PRINCIPAL_TOKENS_PATTERN = PRINCIPAL_TOKENS_PREFIX + '*';
    private static final String ACCESS_REFRESH_INDEX_PREFIX = "imaping.token:access:";
    private static final String ACCESS_REFRESH_INDEX_PATTERN = ACCESS_REFRESH_INDEX_PREFIX + '*';

    private final TokenRedisTemplate<String, Object> client;

    private static Long getTimeout(final Token token, final ZonedDateTime now) {
        long ttl = defaultIfNegative(token.getExpirationPolicy().getTimeToLive());
        long idle = defaultIfNegative(token.getExpirationPolicy().getTimeToIdle());
        long timeout = ttl > 0 && idle > 0 ? Math.min(ttl, idle) : Math.max(ttl, idle);
        if (token instanceof RefreshToken refreshToken && refreshToken.getAbsoluteExpirationTime() != null) {
            Duration remaining = Duration.between(now, refreshToken.getAbsoluteExpirationTime());
            long remainingSeconds = Math.max(1L, remaining.getSeconds());
            timeout = timeout > 0 ? Math.min(timeout, remainingSeconds) : remainingSeconds;
        }
        if (timeout > Integer.MAX_VALUE) {
            return (long) Integer.MAX_VALUE;
        } else if (timeout <= 0) {
            return 0L;
        }
        return timeout;
    }

    private static long defaultIfNegative(final Long value) {
        return value == null || value < 0 ? 0L : value;
    }

    private static String getTokenRedisKey(final String tokenId) {
        return TOKEN_DATA_PREFIX + StringUtils.trimToEmpty(tokenId);
    }

    private static String getTokenOwnerIndexKey(final String tokenId) {
        return TOKEN_OWNER_INDEX_PREFIX + StringUtils.trimToEmpty(tokenId);
    }

    private static String getPrincipalTokensKey(final String principalId) {
        return PRINCIPAL_TOKENS_PREFIX + StringUtils.trimToEmpty(principalId);
    }

    private static String getAccessRefreshIndexKey(final String accessTokenId) {
        return ACCESS_REFRESH_INDEX_PREFIX + StringUtils.trimToEmpty(accessTokenId);
    }

    @Override
    public long deleteAll() {
        val tokenKeys = getKeysStream(TOKEN_DATA_PATTERN).collect(Collectors.toCollection(LinkedHashSet::new));
        val indexKeys = getKeysStream(TOKEN_OWNER_INDEX_PATTERN).collect(Collectors.toCollection(LinkedHashSet::new));
        val principalKeys = getKeysStream(PRINCIPAL_TOKENS_PATTERN).collect(Collectors.toCollection(LinkedHashSet::new));
        val accessKeys = getKeysStream(ACCESS_REFRESH_INDEX_PATTERN).collect(Collectors.toCollection(LinkedHashSet::new));
        deleteKeys(accessKeys);
        deleteKeys(indexKeys);
        deleteKeys(principalKeys);
        deleteKeys(tokenKeys);
        return tokenKeys.size();
    }

    @Override
    public long deleteSingleToken(final String tokenId) {
        if (StringUtils.isBlank(tokenId)) {
            return 0;
        }
        final String normalizedTokenId = tokenId.trim();
        final String tokenKey = getTokenRedisKey(normalizedTokenId);
        final boolean tokenExisted = BooleanUtils.isTrue(client.hasKey(tokenKey));
        final String accessTokenId = resolveAccessTokenId(normalizedTokenId);
        cleanupTokenIndexes(normalizedTokenId, resolvePrincipalId(normalizedTokenId));
        cleanupAccessRefreshIndex(accessTokenId, normalizedTokenId);
        return tokenExisted ? 1 : 0;
    }

    /**
     * 吊销与指定 access token 关联的全部 refresh token.
     *
     * <p>依赖 {@code imaping.token:access:{accessTokenId}} 集合索引,避免遍历整个键空间.</p>
     */
    @Override
    public int deleteRefreshTokensFor(final String accessTokenId) {
        final String normalizedAccessTokenId = StringUtils.trimToNull(accessTokenId);
        if (normalizedAccessTokenId == null) {
            return 0;
        }
        final String accessKey = getAccessRefreshIndexKey(normalizedAccessTokenId);
        final Set<Object> members = client.opsForSet().members(accessKey);
        if (members == null || members.isEmpty()) {
            return 0;
        }
        int deleted = 0;
        boolean allSucceeded = true;
        for (final Object member : members) {
            try {
                deleted += deleteToken(String.valueOf(member));
            } catch (final Exception e) {
                allSucceeded = false;
                log.error("Failed to delete the refresh token [{}] of access token [{}]",
                        member, normalizedAccessTokenId, e);
            }
        }
        if (allSucceeded) {
            client.delete(accessKey);
        }
        return deleted;
    }

    @Override
    public void addTokentInternal(final Token token) throws Exception {
        try {
            log.debug("Adding token [{}]", token);
            storeToken(token);
        } catch (final Exception e) {
            log.error("Failed to add [{}]", token, e);
            throw e;
        }
    }

    @Override
    public Token getToken(final String tokenId, final Predicate<Token> predicate) {
        try {
            val storedValue = client.boundValueOps(getTokenRedisKey(tokenId)).get();
            if (!(storedValue instanceof Token token)) {
                cleanupTokenIndexes(tokenId, resolvePrincipalId(tokenId));
                return null;
            }
            return predicate.test(token) ? token : null;
        } catch (final Exception e) {
            log.error("Failed fetching [{}]", tokenId, e);
        }
        return null;
    }

    @Override
    public Collection<? extends Token> getTokens() {
        try (val tokensStream = stream()) {
            return tokensStream.collect(Collectors.toSet());
        }
    }

    @Override
    public Stream<? extends Token> stream() {
        return getKeysStream(TOKEN_DATA_PATTERN)
                .map(this::extractTokenId)
                .map(this::getToken)
                .filter(Objects::nonNull);
    }

    @Override
    public Token updateToken(final Token token) throws Exception {
        try {
            log.debug("Updating token [{}]", token);
            if (token == null || token.isExpired()) {
                if (token != null) {
                    deleteToken(token.getId());
                }
                return token;
            }
            return storeToken(token);
        } catch (final Exception e) {
            log.error("Failed to update [{}]", token, e);
            throw e;
        }
    }

    @Override
    public Stream<? extends Token> getTokensFor(final String principalId) {
        if (StringUtils.isBlank(principalId)) {
            return Stream.empty();
        }
        val members = client.opsForSet().members(getPrincipalTokensKey(principalId));
        if (members == null || members.isEmpty()) {
            return Stream.empty();
        }
        return members.stream()
                .map(String::valueOf)
                .map(tokenId -> toSessionToken(principalId, tokenId))
                .filter(Objects::nonNull);
    }

    @Override
    public Stream<? extends Token> getSessionsFor(final String principalId) {
        return getTokensFor(principalId).filter(TimeoutAccessToken.class::isInstance);
    }

    private Token storeToken(final Token token) {
        if (token.isExpired()) {
            log.debug("Skipping storing expired token [{}]", token.getId());
            return token;
        }
        final Clock clock = token.getExpirationPolicy() != null ? token.getExpirationPolicy().getClock() : Clock.systemUTC();
        final ZonedDateTime now = ZonedDateTime.now(clock);
        if (token instanceof RefreshToken refreshToken
                && refreshToken.getAbsoluteExpirationTime() != null
                && !refreshToken.getAbsoluteExpirationTime().isAfter(now)) {
            log.debug("Skipping storing refresh token [{}] whose absolute expiration has elapsed", token.getId());
            return token;
        }
        final String tokenId = token.getId();
        final String principalId = getPrincipalIdFrom(token);
        final String previousPrincipalId = resolvePrincipalId(tokenId);
        if (StringUtils.isNotBlank(previousPrincipalId) && !StringUtils.equals(previousPrincipalId, principalId)) {
            cleanupPrincipalSession(previousPrincipalId, tokenId);
        }
        final long timeout = getTimeout(token, now);
        storeValue(getTokenRedisKey(tokenId), token, timeout);
        if (StringUtils.isNotBlank(principalId)) {
            storeValue(getTokenOwnerIndexKey(tokenId), principalId, timeout);
            client.opsForSet().add(getPrincipalTokensKey(principalId), tokenId);
        } else {
            client.delete(getTokenOwnerIndexKey(tokenId));
        }
        if (token instanceof RefreshToken refreshToken) {
            storeAccessRefreshIndex(refreshToken.getAccessTokenId(), tokenId, timeout);
        }
        return token;
    }

    private void storeAccessRefreshIndex(final String accessTokenId, final String refreshTokenId, final long timeout) {
        final String normalizedAccessTokenId = StringUtils.trimToNull(accessTokenId);
        if (normalizedAccessTokenId == null) {
            return;
        }
        final String accessKey = getAccessRefreshIndexKey(normalizedAccessTokenId);
        final Long existingTtl = client.getExpire(accessKey, TimeUnit.SECONDS);
        client.opsForSet().add(accessKey, refreshTokenId);
        if (timeout <= 0) {
            if (existingTtl == null || existingTtl >= 0) {
                client.persist(accessKey);
            }
            return;
        }
        if (existingTtl == null || existingTtl == -2L || (existingTtl >= 0 && existingTtl < timeout)) {
            client.expire(accessKey, timeout, TimeUnit.SECONDS);
        }
    }

    private void cleanupAccessRefreshIndex(final String accessTokenId, final String refreshTokenId) {
        if (StringUtils.isBlank(accessTokenId)) {
            return;
        }
        final String accessKey = getAccessRefreshIndexKey(accessTokenId);
        client.opsForSet().remove(accessKey, refreshTokenId);
        final Long size = client.opsForSet().size(accessKey);
        if (size != null && size == 0) {
            client.delete(accessKey);
        }
    }

    private String resolveAccessTokenId(final String tokenId) {
        final Object value = client.boundValueOps(getTokenRedisKey(tokenId)).get();
        if (value instanceof RefreshToken refreshToken) {
            return StringUtils.trimToNull(refreshToken.getAccessTokenId());
        }
        return null;
    }

    private void storeValue(final String key, final Object value, final long timeout) {
        if (timeout <= 0) {
            client.opsForValue().set(key, value);
            return;
        }
        client.opsForValue().set(key, value, timeout, TimeUnit.SECONDS);
    }

    private String resolvePrincipalId(final String tokenId) {
        if (StringUtils.isBlank(tokenId)) {
            return StringUtils.EMPTY;
        }
        final Object indexedValue = client.boundValueOps(getTokenOwnerIndexKey(tokenId.trim())).get();
        if (indexedValue instanceof String indexedPrincipalId) {
            return indexedPrincipalId;
        }
        final Object tokenValue = client.boundValueOps(getTokenRedisKey(tokenId.trim())).get();
        if (tokenValue instanceof Token token) {
            return getPrincipalIdFrom(token);
        }
        return StringUtils.EMPTY;
    }

    private Token toSessionToken(final String principalId, final String tokenId) {
        final Token token = getToken(tokenId);
        if (token == null || !StringUtils.equals(principalId, getPrincipalIdFrom(token))) {
            cleanupPrincipalSession(principalId, tokenId);
            return null;
        }
        return token;
    }

    private void cleanupTokenIndexes(final String tokenId, final String principalId) {
        deleteKeys(Set.of(getTokenRedisKey(tokenId), getTokenOwnerIndexKey(tokenId)));
        cleanupPrincipalSession(principalId, tokenId);
    }

    private void cleanupPrincipalSession(final String principalId, final String tokenId) {
        if (StringUtils.isBlank(principalId)) {
            return;
        }
        final String principalKey = getPrincipalTokensKey(principalId);
        client.opsForSet().remove(principalKey, tokenId);
        Long size = client.opsForSet().size(principalKey);
        if (size != null && size == 0) {
            client.delete(principalKey);
        }
    }

    private void deleteKeys(final Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        client.delete(keys);
    }

    private String extractTokenId(final String tokenKey) {
        return StringUtils.removeStart(tokenKey, TOKEN_DATA_PREFIX);
    }

    private Stream<String> getKeysStream(final String pattern) {
        return client.scan(pattern, DEFAULT_SCAN_COUNT);
    }
}

