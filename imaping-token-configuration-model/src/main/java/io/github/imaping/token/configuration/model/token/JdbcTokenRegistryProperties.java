package io.github.imaping.token.configuration.model.token;

import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

/**
 * 关系型数据库 (JDBC) Token 注册表配置属性类.
 *
 * <p>配置类仅在内存中使用,无需序列化.</p>
 *
 * <p>默认关闭:引入依赖不会自动接管 Token 存储,必须显式配置
 * {@code imaping.token.registry.jdbc.enabled=true}.</p>
 *
 * <p>方言与建表策略见 {@link #dialect} 与 {@link #schemaInitialization}.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Getter
@Setter
@Accessors(chain = true)
public class JdbcTokenRegistryProperties {

    /**
     * 是否启用数据库注册表.默认关闭,避免引入依赖即改变既有存储行为.
     */
    private boolean enabled = false;

    /**
     * 数据库方言.
     *
     * <p>取值 {@code auto} 表示按 JDBC 元数据(产品名与版本)自动识别;也可以显式指定为
     * {@code postgresql} / {@code mariadb} / {@code mysql},用于驱动上报信息不准确的场景.</p>
     *
     * <p>方言决定了使用哪份建表脚本,以及分页语句等语法差异;未识别的数据库会在需要执行 DDL 时
     * 直接启动失败,并提示可显式配置的取值.</p>
     */
    private String dialect = "auto";

    /**
     * 建表策略:表不存在时是否由本模块创建.
     *
     * <p>默认 {@link JdbcTokenSchemaInitializationMode#CREATE},即表缺失时按方言执行幂等建表脚本;
     * 表已存在时只做结构校验,不修改已有表.</p>
     */
    private JdbcTokenSchemaInitializationMode schemaInitialization = JdbcTokenSchemaInitializationMode.CREATE;

    /**
     * 单批读取/删除的行数上限.用于分批扫描与批删,避免一次加载或删除过多数据.
     */
    private int batchSize = 500;

    /**
     * 清理器执行多少次按时间过期删除后,额外做一次全量语义复核.
     *
     * <p>用于捕获"按过期时间尚未到期、但 Token 自身已判定过期"的行(例如被显式标记过期);
     * 设置为 {@code 0} 表示不进行全量复核.</p>
     */
    private int fullScanInterval = 60;

}
