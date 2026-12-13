package io.github.imaping.token.jdbc.registry;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * Token 注册表 Mapper.
 *
 * <p>仅使用 MyBatis-Plus 提供的单表 CRUD 与 {@code Wrapper} 能力,不额外声明自定义 SQL;
 * 显式忽略宿主业务的多租户、动态表名、数据权限与防全表删除等拦截器,避免干扰注册表内部操作.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Mapper
@InterceptorIgnore(
        tenantLine = "true",
        dynamicTableName = "true",
        blockAttack = "true",
        illegalSql = "true",
        dataPermission = "true"
)
public interface TokenRegistryMapper extends BaseMapper<JdbcTokenEntity> {
}
