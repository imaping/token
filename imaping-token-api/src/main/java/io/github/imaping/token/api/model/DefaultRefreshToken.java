package io.github.imaping.token.api.model;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.github.imaping.token.api.authentication.Authentication;
import io.github.imaping.token.api.expiration.ExpirationPolicy;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Clock;
import java.time.ZonedDateTime;

/**
 * 默认的 refresh token 实现。
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.CLASS)
@Setter
@NoArgsConstructor
@Getter
public class DefaultRefreshToken extends AbstractToken implements RefreshToken {

    private static final long serialVersionUID = 8822269190667448514L;

    private String accessTokenId;

    private ZonedDateTime absoluteExpirationTime;

    public DefaultRefreshToken(final String id,
                               final ExpirationPolicy expirationPolicy,
                               final Authentication<?> authentication,
                               final String accessTokenId) {
        this(id, expirationPolicy, authentication, accessTokenId, null);
    }

    public DefaultRefreshToken(final String id,
                               final ExpirationPolicy expirationPolicy,
                               final Authentication<?> authentication,
                               final String accessTokenId,
                               final ZonedDateTime absoluteExpirationTime) {
        super(id, expirationPolicy, authentication);
        this.accessTokenId = accessTokenId;
        this.absoluteExpirationTime = absoluteExpirationTime;
    }

    @Override
    public boolean isExpired() {
        if (super.isExpired()) {
            return true;
        }
        if (this.absoluteExpirationTime != null) {
            final Clock clock = getExpirationPolicy() != null ? getExpirationPolicy().getClock() : Clock.systemUTC();
            return !this.absoluteExpirationTime.isAfter(ZonedDateTime.now(clock));
        }
        return false;
    }

    @Override
    public String getPrefix() {
        return PREFIX;
    }
}
