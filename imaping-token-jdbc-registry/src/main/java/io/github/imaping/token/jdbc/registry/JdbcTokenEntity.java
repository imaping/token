package io.github.imaping.token.jdbc.registry;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.imaping.token.api.model.Token;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * Token 注册表的持久化实体.
 *
 * <p>采用"JSON 载荷 + 冗余索引列"的存储模型:完整 Token 序列化后存入 {@code payload},
 * 同时把主键、类型、主体、过期时间等常用筛选维度冗余成独立列以支撑索引查询.</p>
 *
 * <p>表名固定为 {@value #TABLE_NAME},不开放配置,避免动态表名带来的注入与插件复杂度.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Getter
@Setter
@ToString(exclude = "payload")
@Accessors(chain = true)
@TableName(value = JdbcTokenEntity.TABLE_NAME, autoResultMap = true)
public class JdbcTokenEntity {

    /**
     * 表名.
     */
    public static final String TABLE_NAME = "imaping_token";

    /**
     * Token 主键.
     */
    @TableId(value = "id", type = IdType.INPUT)
    private String id;

    /**
     * Token 实现类全限定名,用于按类型筛选.
     */
    @TableField(value = "token_type", updateStrategy = FieldStrategy.ALWAYS)
    private String tokenType;

    /**
     * 令牌主体标识,非认证类 Token 为空.
     */
    @TableField(value = "principal_id", updateStrategy = FieldStrategy.ALWAYS)
    private String principalId;

    /**
     * 创建时间 (UTC).
     */
    @TableField(value = "creation_time", updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime creationTime;

    /**
     * 过期时间 (UTC).为 {@code null} 表示 Token 自身不带时间上限.
     */
    @TableField(value = "expiration_time", updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime expirationTime;

    /**
     * 最后一次使用时间 (UTC).
     */
    @TableField(value = "last_used_time", updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime lastUsedTime;

    /**
     * 会话标记:{@code 1} 表示会话类 Token ({@link io.github.imaping.token.api.model.TimeoutAccessToken}).
     */
    @TableField(value = "session_flag", updateStrategy = FieldStrategy.ALWAYS)
    private Integer sessionFlag;

    /**
     * 关联的 access token 标识,仅 refresh token 有值.
     *
     * <p>用于在吊销/踢出会话时由 access token 反查到需要一并吊销的 refresh token.</p>
     */
    @TableField(value = "access_token_id", updateStrategy = FieldStrategy.ALWAYS)
    private String accessTokenId;

    /**
     * Token 的 JSON 载荷.
     */
    @TableField(value = "payload", typeHandler = TokenJsonTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private Token payload;
}
