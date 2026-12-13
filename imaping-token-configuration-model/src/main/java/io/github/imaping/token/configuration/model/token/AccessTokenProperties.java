package io.github.imaping.token.configuration.model.token;

import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import org.springframework.boot.context.properties.NestedConfigurationProperty;

import java.time.Duration;

/**
 * 访问令牌配置属性类.
 *
 * <p>配置类仅在内存中使用,无需序列化.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Getter
@Setter
@Accessors(chain = true)
public class AccessTokenProperties {

    private String timeToKillInSeconds = "PT2H";

    private boolean createAsJwt;

    /**
     * 资源鉴权时写回 Token 使用状态 (使用次数、最后使用时间) 的最小间隔.
     *
     * <p>默认为 30 秒,即同一 Token 在 30 秒内只落库一次,避免“每请求一次写”。
     * 设置为 {@code PT0S} 表示每次鉴权都写回.</p>
     */
    private Duration usageWriteInterval = Duration.ofSeconds(30);

    /**
     * Token 传输介质配置。
     */
    @NestedConfigurationProperty
    private TokenTransportProperties transport = new TokenTransportProperties();

    /**
     * Cookie 安全属性配置。
     */
    @NestedConfigurationProperty
    private TokenCookieProperties cookie = new TokenCookieProperties();

    /**
     * 认证失败后的跳转安全配置。
     */
    @NestedConfigurationProperty
    private TokenFailureRedirectProperties failureRedirect = new TokenFailureRedirectProperties();

    /**
     * JWT 配置。
     */
    @NestedConfigurationProperty
    private TokenJwtProperties jwt = new TokenJwtProperties();
}

