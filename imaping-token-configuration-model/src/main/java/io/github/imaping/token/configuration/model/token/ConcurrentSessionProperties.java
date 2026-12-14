package io.github.imaping.token.configuration.model.token;

import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

import java.util.ArrayList;
import java.util.List;

/**
 * 并发会话控制配置。
 */
@Getter
@Setter
@Accessors(chain = true)
public class ConcurrentSessionProperties {

    /**
     * 是否启用同账号并发会话控制。
     */
    private boolean enabled = false;

    /**
     * 同一账号允许同时在线的最大会话数。
     */
    private int maxSessions = 1;

    /**
     * 超限后的处理策略。
     */
    private ConcurrentSessionOverflowStrategy overflowStrategy = ConcurrentSessionOverflowStrategy.INVALIDATE_OLDEST;

    /**
     * 启用并发会话控制的 Token 类型列表。
     *
     * <p>支持简单类名、完整类名、接口或父类名，仅作用于会话/访问令牌类型；
     * {@code RefreshToken} 会被自动排除，不会作为独立会话计数，而是随其关联会话一并吊销或清理。</p>
     */
    private List<String> enabledTokenTypes = new ArrayList<>(List.of("TimeoutAccessToken"));
}

