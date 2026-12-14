package io.github.imaping.token.configuration.model.token;

import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import org.springframework.boot.context.properties.NestedConfigurationProperty;

/**
 * Refresh Token 配置。
 */
@Getter
@Setter
@Accessors(chain = true)
public class RefreshTokenProperties {

    /**
     * 是否启用 refresh token 机制。
     */
    private boolean enabled = true;

    /**
     * Refresh token 签发模式。
     *
     * <p>默认为 {@link RefreshTokenIssueMode#ALWAYS} 以兼容既有行为；
     * 若普通有状态会话依赖滑动超时且不需要离线续签，推荐配置为 {@link RefreshTokenIssueMode#JWT_ONLY}。</p>
     */
    private RefreshTokenIssueMode issueMode = RefreshTokenIssueMode.ALWAYS;

    /**
     * 单次签发的 Refresh token 固定有效期。
     *
     * <p>支持 ISO-8601（如 {@code P30D}）或秒数；{@code 0}/{@code NEVER} 表示立即过期，
     * {@code -1}/{@code INFINITE} 表示近似无限（上限 {@link Integer#MAX_VALUE} 秒）。</p>
     */
    private String timeToKillInSeconds = "P30D";

    /**
     * 同一登录会话（Refresh Token 轮换链）的绝对最大有效期上限。
     *
     * <p>默认为 {@code null}（不额外限制绝对上限，以保持既有行为向后兼容）；
     * 若需防止通过持续轮换无限延长会话，建议显式配置为正数时长（如 {@code P30D} / {@code P90D}）。</p>
     *
     * <p>字面量语义与 {@link #timeToKillInSeconds} 保持一致：留空 / {@code null} / {@code -1} / {@code INFINITE}
     * 表示不限制绝对上限；{@code 0} / {@code NEVER} 表示 0 秒（立即到期）。</p>
     */
    private String absoluteTimeToLiveInSeconds;

    /**
     * Refresh token Cookie 名称。
     */
    private String cookieName = "refresh_token";

    /**
     * Refresh token Cookie 安全配置。
     *
     * <p>生产环境建议将 {@code path} 缩小到认证/刷新接口路径前缀（如 {@code /auth} 或 {@code /refresh}），
     * 并结合 HTTPS 开启 {@code secure=true}，以降低普通业务请求暴露 Refresh Token 的风险。</p>
     */
    @NestedConfigurationProperty
    private TokenCookieProperties cookie = new TokenCookieProperties().setSameSite("Strict");
}
