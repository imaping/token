package io.github.imaping.token.configuration.model.token;

/**
 * 数据库 Token 注册表的建表策略.
 *
 * <p>模块只负责判断"本模块的表是否需要创建",不会修改已存在表的结构;
 * 与 CAS 的 {@code ddl-auto} 语义对齐,差别在于建表脚本本身是幂等的
 * ({@code CREATE TABLE IF NOT EXISTS}),因此 {@link #CREATE} 可以重复执行.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
public enum JdbcTokenSchemaInitializationMode {

    /**
     * 表不存在时按识别到的数据库方言执行建表脚本;表已存在时只做结构校验.
     *
     * <p>默认策略:引入模块并开启数据库注册表后,即使忘记初始化表也能直接启动.</p>
     */
    CREATE,

    /**
     * 只校验表结构,不创建表.表不存在时启动失败,并提示应执行的建表脚本.
     *
     * <p>适用于由 DBA / 数据库迁移工具(Flyway、Liquibase)统一管理表结构的场景.</p>
     */
    VALIDATE,

    /**
     * 完全不接触表结构:既不创建也不校验.
     *
     * <p>适用于运行账号没有 DDL 权限,且已手工建表的场景.</p>
     */
    NONE
}
