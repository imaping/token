package io.github.imaping.token.api.refresh;

import io.github.imaping.token.api.authentication.Authentication;
import io.github.imaping.token.api.model.RefreshToken;

/**
 * Refresh Token 续签时的认证主体刷新与状态校验钩子。
 *
 * <p>业务方可通过注册同名 Bean（{@value #BEAN_NAME}）覆盖默认实现，在续签前校验账号是否被禁用/锁定，
 * 并重新加载最新的角色与用户信息，避免长期有效的 Refresh Token 持续签发过期权限快照。</p>
 *
 * <p>若账号已失效或不允许续签，实现类可直接抛出 {@link io.github.imaping.token.api.exception.TokenAuthenticationException}
 * 或返回 {@code null}，刷新服务将阻断本次续签并吊销关联令牌。</p>
 */
@FunctionalInterface
public interface TokenAuthenticationRefresher {

    String BEAN_NAME = "tokenAuthenticationRefresher";

    /**
     * 在续签时刷新并校验认证主体。
     *
     * @param authentication Refresh Token 中保存的历史认证主体
     * @param refreshToken   当前参与续签的 Refresh Token
     * @return 最新的认证主体；返回 {@code null} 表示拒绝续签
     * @throws Exception 校验失败或拒绝续签时抛出异常
     */
    Authentication<?> refresh(Authentication<?> authentication, RefreshToken refreshToken) throws Exception;

    /**
     * 默认空操作实现：直接沿用原认证主体。
     */
    static TokenAuthenticationRefresher identity() {
        return (authentication, refreshToken) -> authentication;
    }
}
