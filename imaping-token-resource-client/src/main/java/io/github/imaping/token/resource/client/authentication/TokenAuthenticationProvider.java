package io.github.imaping.token.resource.client.authentication;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.imaping.token.api.authentication.AuthenticationAwareToken;
import io.github.imaping.token.api.authentication.DefaultBearerTokenAuthenticationToken;
import io.github.imaping.token.api.authentication.DefaultTokenAuthentication;
import io.github.imaping.token.api.jwt.AccessTokenCodec;
import io.github.imaping.token.api.jwt.DecodedAccessToken;
import io.github.imaping.token.api.model.RefreshToken;
import io.github.imaping.token.api.model.Token;
import io.github.imaping.token.api.registry.TokenRegistry;
import io.github.imaping.token.api.exception.TokenAuthenticationException;
import io.github.imaping.token.api.exception.TokenError;
import io.jsonwebtoken.JwtException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

@Slf4j
public class TokenAuthenticationProvider implements AuthenticationProvider {

    /**
     * 使用状态写回间隔的内存记录上限,避免长时间运行后无限增长.
     */
    private static final long MAX_USAGE_CACHE_SIZE = 100_000L;

    /**
     * 未显式配置时的默认写回间隔.
     */
    private static final Duration DEFAULT_USAGE_WRITE_INTERVAL = Duration.ofSeconds(30);

    private final TokenRegistry tokenRegistry;
    private final AccessTokenCodec accessTokenCodec;
    private final Duration usageWriteInterval;
    private final Cache<String, Long> usageWriteTimes;

    public TokenAuthenticationProvider(final TokenRegistry tokenRegistry, final AccessTokenCodec accessTokenCodec) {
        this(tokenRegistry, accessTokenCodec, DEFAULT_USAGE_WRITE_INTERVAL);
    }

    public TokenAuthenticationProvider(final TokenRegistry tokenRegistry,
                                       final AccessTokenCodec accessTokenCodec,
                                       final Duration usageWriteInterval) {
        this.tokenRegistry = tokenRegistry;
        this.accessTokenCodec = accessTokenCodec;
        this.usageWriteInterval = usageWriteInterval == null ? Duration.ZERO : usageWriteInterval;
        final Duration expireAfter = this.usageWriteInterval.isZero() || this.usageWriteInterval.isNegative()
                ? Duration.ofMinutes(1)
                : this.usageWriteInterval.multipliedBy(2);
        this.usageWriteTimes = Caffeine.newBuilder()
                .maximumSize(MAX_USAGE_CACHE_SIZE)
                .expireAfterWrite(expireAfter)
                .build();
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        if (!(authentication instanceof DefaultBearerTokenAuthenticationToken)) {
            return null;
        }
        DefaultBearerTokenAuthenticationToken authenticationToken = (DefaultBearerTokenAuthenticationToken) authentication;
        final DecodedAccessToken decodedToken;
        try {
            decodedToken = accessTokenCodec.decode(authenticationToken.getToken());
        } catch (JwtException ex) {
            TokenError tokenError = new TokenError(TokenError.INVALID_TOKEN,
                    HttpStatus.UNAUTHORIZED,
                    "Provided access token is malformed or signature validation failed");
            throw new TokenAuthenticationException(tokenError, ex);
        }
        final String tokenId = decodedToken.getTokenId();
        final Token token = tokenRegistry.getToken(tokenId);
        if (token == null || token.isExpired()) {
            log.error("Provided token [{}] is either not found in the token registry or has expired", tokenId);
            TokenError tokenError = new TokenError(TokenError.INVALID_TOKEN,
                    HttpStatus.UNAUTHORIZED,
                    String.format("Provided token [%s] is either not found in the token registry or has expired", tokenId));
            throw new TokenAuthenticationException(tokenError);
        }
        if (token instanceof RefreshToken) {
            TokenError tokenError = new TokenError(TokenError.INVALID_TOKEN,
                    HttpStatus.UNAUTHORIZED,
                    String.format("Provided token [%s] is a refresh token and cannot be used for resource access", tokenId));
            throw new TokenAuthenticationException(tokenError);
        }
        updateTokenUsage(token);
        AuthenticationAwareToken authenticationAwareToken = (AuthenticationAwareToken) token;
        Set<String> roles = authenticationAwareToken.getAuthentication().getPrincipal().getUserInfo().getRoles();
        Collection<SimpleGrantedAuthority> authorities = null;
        if (roles != null) authorities = roles.stream().map(SimpleGrantedAuthority::new).collect(Collectors.toCollection(() -> new ArrayList<>(roles.size())));
        return new DefaultTokenAuthentication(authenticationAwareToken.getAuthentication(), decodedToken.getTokenValue(), tokenId, authorities);
    }


    protected void updateTokenUsage(final Token token) {
        try {
            token.update();
            if (token.isExpired()) {
                tokenRegistry.deleteToken(token.getId());
                return;
            }
            if (!shouldWriteUsage(token)) {
                return;
            }
            tokenRegistry.updateToken(token);
        } catch (Exception e) {
            log.error("update token error", e);
        }
    }

    /**
     * 判定是否需要把使用状态写回注册表.
     *
     * <p>资源鉴权是高频路径,每次都落库会造成明显的写放大 (数据库注册表尤其严重).
     * 因此同一 Token 在 {@code imaping.token.access-token.usage-write-interval}
     * 内只写回一次,代价是滑动过期的判定最多延后一个间隔.</p>
     */
    private boolean shouldWriteUsage(final Token token) {
        if (usageWriteInterval.isZero() || usageWriteInterval.isNegative()) {
            return true;
        }
        final long now = System.currentTimeMillis();
        final long intervalMs = usageWriteInterval.toMillis();
        final AtomicBoolean shouldWrite = new AtomicBoolean(false);
        usageWriteTimes.asMap().compute(token.getId(), (key, previous) -> {
            if (previous == null || now - previous >= intervalMs) {
                shouldWrite.set(true);
                return now;
            }
            return previous;
        });
        return shouldWrite.get();
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return DefaultBearerTokenAuthenticationToken.class.isAssignableFrom(authentication);
    }
}

