package io.github.imaping.token.api.registry;

import io.github.imaping.token.api.authentication.AuthenticationAwareToken;
import io.github.imaping.token.api.model.RefreshToken;
import io.github.imaping.token.api.model.TimeoutAccessToken;
import io.github.imaping.token.api.model.Token;
import org.jooq.lambda.Unchecked;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Stream;

public interface TokenRegistry {

    /**
     * Default bean name.
     */
    String BEAN_NAME = "tokenRegistry";

    /**
     * Add a token to the registry. Token storage is based on the token id.
     *
     * @param token The token we wish to add to the cache.
     * @throws Exception the exception
     */
    void addToken(Token token) throws Exception;

    /**
     * Save.
     *
     * @param toSave the to save
     * @throws Exception the exception
     */
    default void addToken(final Stream<? extends Token> toSave) throws Exception {
        toSave.forEach(Unchecked.consumer(this::addToken));
    }

    /**
     * Retrieve a token from the registry. If the token retrieved does not
     * match the expected class, an InvalidTokenException is thrown.
     *
     * @param <T>     the generic token type to return that extends {@link Token}
     * @param tokenId the id of the token we wish to retrieve.
     * @param clazz   The expected class of the token we wish to retrieve.
     * @return the requested token.
     */
    <T extends Token> T getToken(String tokenId, Class<T> clazz);

    /**
     * Retrieve a token from the registry.
     *
     * @param tokenId the id of the token we wish to retrieve
     * @return the requested token.
     */
    Token getToken(String tokenId);

    /**
     * Gets token from registry using a predicate.
     *
     * @param tokenId   the token id
     * @param predicate the predicate that tests the token
     * @return the token
     */
    Token getToken(String tokenId, Predicate<Token> predicate);

    /**
     * 从注册表中删除指定 Token.
     *
     * <p>删除只作用于该 Token 自身,不会连带删除与其关联的其他 Token;若需要同时吊销
     * 某个 access token 对应的 refresh token,请显式调用 {@link #deleteRefreshTokensFor(String)}.</p>
     *
     * @param tokenId 待删除的 Token 标识
     * @return 实际删除的 Token 数量
     * @throws Exception the exception
     */
    int deleteToken(String tokenId) throws Exception;

    /**
     * 从注册表中删除指定 Token.
     *
     * <p>删除只作用于该 Token 自身,不会连带删除与其关联的其他 Token.</p>
     *
     * @param token 待删除的 Token
     * @return 实际删除的 Token 数量
     * @throws Exception the exception
     */
    int deleteToken(Token token) throws Exception;

    /**
     * 吊销与指定 access token 关联的所有 refresh token.
     *
     * <p>默认实现通过遍历注册表并按 {@link RefreshToken#getAccessTokenId()} 匹配,
     * 适用于遍历成本可控的实现 (内存 / 缓存 / Redis);数据库实现应覆盖为带索引的查询.</p>
     *
     * @param accessTokenId access token 标识
     * @return 删除的 refresh token 数量
     * @throws Exception the exception
     */
    default int deleteRefreshTokensFor(final String accessTokenId) throws Exception {
        if (accessTokenId == null || accessTokenId.isBlank()) {
            return 0;
        }
        final List<String> refreshTokenIds;
        try (Stream<? extends Token> tokens = getTokens(
                token -> token instanceof RefreshToken refreshToken
                        && accessTokenId.equals(refreshToken.getAccessTokenId()))) {
            refreshTokenIds = tokens.map(Token::getId).filter(Objects::nonNull).toList();
        }
        int deleted = 0;
        for (final String refreshTokenId : refreshTokenIds) {
            deleted += deleteToken(refreshTokenId);
        }
        return deleted;
    }

    /**
     * Delete all tokens from the registry.
     *
     * @return the number of tokens deleted.
     */
    long deleteAll();

    /**
     * Retrieve all tokens from the registry.
     *
     * @return collection of tokens currently stored in the registry. Tokens might or might not be valid i.e. expired.
     */
    Collection<? extends Token> getTokens();

    /**
     * Gets tokens as a stream having applied a predicate.
     * <p>
     * The returning stream may be bound to an IO channel (such as database connection),
     * so it should be properly closed after usage.
     *
     * @param predicate the predicate
     * @return the tokens
     */
    default Stream<? extends Token> getTokens(final Predicate<Token> predicate) {
        return stream().filter(predicate);
    }

    /**
     * Update the received token.
     *
     * @param token the token
     * @return the updated token
     * @throws Exception the exception
     */
    Token updateToken(Token token) throws Exception;

    /**
     * 统计注册表中当前的会话数量.
     *
     * @return 会话类 Token 的数量;实现无法统计时返回 {@link Long#MIN_VALUE}
     */
    long sessionCount();

    /**
     * Gets tokens stream.
     * <p>
     * The returning stream may be bound to an IO channel (such as database connection),
     * so it should be properly closed after usage.
     *
     * @return the tokens stream
     */
    default Stream<? extends Token> stream() {
        return getTokens().stream();
    }

    /**
     * Count the number of single sign-on sessions
     * that are recorded in the token registry for
     * the given user name.
     *
     * @param principalId the principal id
     * @return the count
     */
    long countSessionsFor(String principalId);

    /**
     * Gets sessions for principal.
     *
     * @param principalId the principal id
     * @return the sessions for
     */
    default Stream<? extends Token> getTokensFor(final String principalId) {
        if (principalId == null || principalId.isBlank()) {
            return Stream.empty();
        }
        return getTokens(token -> token instanceof AuthenticationAwareToken authToken
                && !token.isExpired()
                && authToken.getAuthentication() != null
                && authToken.getAuthentication().getPrincipal() != null
                && principalId.equals(authToken.getAuthentication().getPrincipal().getId()));
    }

    default Stream<? extends Token> getSessionsFor(final String principalId) {
        return getTokensFor(principalId).filter(TimeoutAccessToken.class::isInstance);
    }

    /**
     * 吊销指定主体下所有关联的 refresh token，可选排除某个仍需保留的 access token 对应的 refresh token。
     *
     * <p>用于全端下线、踢出其他会话及并发会话控制，防止 access token 过期后残留的 refresh token 绕过吊销。</p>
     *
     * @param principalId          主体标识
     * @param excludeAccessTokenId 需要排除保留的 access token 标识，可为 {@code null}
     * @return 删除的 refresh token 数量
     * @throws Exception the exception
     */
    default int deleteRefreshTokensForPrincipal(final String principalId, final String excludeAccessTokenId) throws Exception {
        if (principalId == null || principalId.isBlank()) {
            return 0;
        }
        final List<String> refreshTokenIds;
        try (Stream<? extends Token> tokens = getTokensFor(principalId)) {
            refreshTokenIds = tokens
                    .filter(RefreshToken.class::isInstance)
                    .map(RefreshToken.class::cast)
                    .filter(refreshToken -> excludeAccessTokenId == null
                            || excludeAccessTokenId.isBlank()
                            || !excludeAccessTokenId.equals(refreshToken.getAccessTokenId()))
                    .map(Token::getId)
                    .filter(Objects::nonNull)
                    .toList();
        }
        int deleted = 0;
        for (final String refreshTokenId : refreshTokenIds) {
            deleted += deleteToken(refreshTokenId);
        }
        return deleted;
    }
}

