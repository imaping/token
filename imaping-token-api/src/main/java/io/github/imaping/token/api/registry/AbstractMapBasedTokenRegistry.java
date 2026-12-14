package io.github.imaping.token.api.registry;

import io.github.imaping.token.api.model.RefreshToken;
import io.github.imaping.token.api.model.Token;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import lombok.val;
import org.apache.commons.lang3.StringUtils;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

@Slf4j
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class AbstractMapBasedTokenRegistry extends AbstractTokenRegistry {

    private final Map<String, Set<String>> accessToRefreshIndex = new ConcurrentHashMap<>();

    @Override
    public void addTokentInternal(final Token token) throws Exception {
        log.debug("Putting token [{}] in registry.", token.getId());
        final Token previous = getMapInstance().put(token.getId(), token);
        if (previous != null && previous != token) {
            removeRefreshTokenIndex(previous);
        }
        indexRefreshToken(token);
    }

    @Override
    public Token getToken(final String tokenId, final Predicate<Token> predicate) {
        if (StringUtils.isBlank(tokenId)) {
            return null;
        }
        val result = getMapInstance().get(tokenId);
        if (result == null) {
            log.debug("Token [{}] could not be found", tokenId);
            return null;
        }
        if (!predicate.test(result)) {
            log.debug("Cannot successfully fetch token [{}]", tokenId);
            return null;
        }
        return result;
    }

    @Override
    public long deleteSingleToken(final String tokenId) {
        if (StringUtils.isBlank(tokenId)) {
            return 0;
        }
        final Token removed = getMapInstance().remove(tokenId);
        if (removed != null) {
            removeRefreshTokenIndex(removed);
            return 1;
        }
        return 0;
    }

    @Override
    public int deleteRefreshTokensFor(final String accessTokenId) throws Exception {
        if (StringUtils.isBlank(accessTokenId)) {
            return 0;
        }
        final String normalizedAccessTokenId = accessTokenId.trim();
        int deleted = 0;
        while (true) {
            final Set<String> refreshTokenIds = accessToRefreshIndex.remove(normalizedAccessTokenId);
            if (refreshTokenIds == null || refreshTokenIds.isEmpty()) {
                return deleted;
            }
            for (final String refreshTokenId : Set.copyOf(refreshTokenIds)) {
                deleted += deleteToken(refreshTokenId);
            }
        }
    }

    @Override
    public long deleteAll() {
        val size = getMapInstance().size();
        getMapInstance().clear();
        accessToRefreshIndex.clear();
        return size;
    }

    @Override
    public Collection<? extends Token> getTokens() {
        return getMapInstance().values();
    }

    @Override
    public Token updateToken(final Token token) throws Exception {
        log.trace("Updating token [{}] in registry...", token.getId());
        addToken(token);
        return token;
    }

    protected void indexRefreshToken(final Token token) {
        if (token instanceof RefreshToken refreshToken
                && StringUtils.isNotBlank(refreshToken.getAccessTokenId())
                && StringUtils.isNotBlank(refreshToken.getId())) {
            final String accessTokenId = refreshToken.getAccessTokenId().trim();
            final String refreshTokenId = refreshToken.getId();
            accessToRefreshIndex.compute(accessTokenId, (key, ids) -> {
                final Set<String> target = ids != null ? ids : ConcurrentHashMap.newKeySet();
                target.add(refreshTokenId);
                return target;
            });
        }
    }

    protected void removeRefreshTokenIndex(final Token token) {
        if (token instanceof RefreshToken refreshToken
                && StringUtils.isNotBlank(refreshToken.getAccessTokenId())
                && StringUtils.isNotBlank(refreshToken.getId())) {
            final String accessTokenId = refreshToken.getAccessTokenId().trim();
            accessToRefreshIndex.computeIfPresent(accessTokenId, (key, ids) -> {
                ids.remove(refreshToken.getId());
                return ids.isEmpty() ? null : ids;
            });
        }
    }

    /**
     * Create map instance, which must ben created during initialization phases
     * and always be the same instance.
     *
     * @return the map
     */
    public abstract Map<String, Token> getMapInstance();
}

