package io.github.imaping.token.configuration.model.token;

import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

/**
 * Token 注册表核心配置属性类.
 *
 * <p>配置类仅在内存中使用,无需序列化.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Getter
@Setter
@Accessors(chain = true)
public class TokenRegistryCoreProperties {

    /**
     * 是否启用分布式锁.
     *
     * <p>设置为 {@code true} 时,注册表操作会尝试使用分布式锁保证多实例下的写入互斥.
     * 若注册表本身已具备分布式锁能力（如 Redis、数据库行锁）,则优先使用该实现的锁;
     * 否则默认锁仅在单个应用节点内生效,直到替换为分布式锁实现.</p>
     */
    private boolean enableLocking = true;
}

