package io.github.imaping.token.api.expiration.builder;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.github.imaping.token.api.expiration.ExpirationPolicy;
import io.github.imaping.token.api.model.Token;
import org.springframework.util.StringUtils;

import java.io.Serializable;
import java.time.Duration;

@FunctionalInterface
@JsonTypeInfo(use = JsonTypeInfo.Id.CLASS)
public interface ExpirationPolicyBuilder<T extends Token> extends Serializable {

    /**
     * Method build token expiration policy.
     *
     * @return - the policy
     */
    ExpirationPolicy buildTokenExpirationPolicy();

    default Duration newDuration(final String value) {
        return parseDuration(value);
    }

    static Duration parseDuration(final String value) {
        if (!StringUtils.hasText(value)) {
            return Duration.ZERO;
        }
        final String trimmed = value.trim();
        if ("0".equalsIgnoreCase(trimmed) || "NEVER".equalsIgnoreCase(trimmed)) {
            return Duration.ZERO;
        }
        if ("-1".equalsIgnoreCase(trimmed) || "INFINITE".equalsIgnoreCase(trimmed)) {
            return Duration.ofSeconds(Integer.MAX_VALUE);
        }
        if (isSignedInteger(trimmed)) {
            long seconds = Long.parseLong(trimmed);
            return seconds <= 0 ? Duration.ZERO : Duration.ofSeconds(seconds);
        }
        return Duration.parse(trimmed);
    }

    private static boolean isSignedInteger(final String value) {
        int start = 0;
        if (value.startsWith("+") || value.startsWith("-")) {
            if (value.length() == 1) {
                return false;
            }
            start = 1;
        }
        for (int i = start; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}

