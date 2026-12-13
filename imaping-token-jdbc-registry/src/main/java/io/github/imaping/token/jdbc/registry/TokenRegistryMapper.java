package io.github.imaping.token.jdbc.registry;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * Token 注册表 Mapper.
 *
 * <p>仅使用 MyBatis-Plus 提供的单表 CRUD 与 {@code Wrapper} 能力,不额外声明自定义 SQL.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Mapper
public interface TokenRegistryMapper extends BaseMapper<JdbcTokenEntity> {
}
