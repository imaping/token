package io.github.imaping.token.jdbc.registry.dialect;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 数据库注册表支持的数据库方言.
 *
 * <p>每个方言携带两样与数据库强相关的东西:一份建表脚本,以及分页/限量语句的写法.
 * 参照 CAS ({@code JpaTicketEntityFactory} 按 dialect 选择实体与列定义) 的做法,
 * 把"按数据库分叉"的部分收敛到方言枚举,新增数据库只需要:</p>
 * <ol>
 *     <li>在本枚举里增加一个常量,声明方言标识、建表脚本位置与驱动上报的产品名别名;</li>
 *     <li>在 {@code src/main/resources/db} 下补充对应的建表脚本;</li>
 *     <li>若分页语法与 {@code LIMIT} 不同,覆盖 {@link #limitClause(int)}.</li>
 * </ol>
 *
 * <p>已支持:PostgreSQL、MariaDB、MySQL.未识别的数据库不会在启动时被静默接受,
 * 而是由 DDL 流程给出明确的不支持提示.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Getter
@RequiredArgsConstructor
public enum TokenRegistryDialect {

    /**
     * PostgreSQL 12+.
     */
    POSTGRESQL("postgresql", "db/token-registry-postgresql.sql", Set.of("postgresql", "postgres")),

    /**
     * MariaDB 10.4+.
     */
    MARIADB("mariadb", "db/token-registry-mariadb.sql", Set.of("mariadb")),

    /**
     * MySQL 8.0+.
     */
    MYSQL("mysql", "db/token-registry-mysql.sql", Set.of("mysql"));

    /**
     * 配置值:{@code auto} 表示按数据库元信息自动识别.
     */
    public static final String AUTO = "auto";

    /**
     * 方言标识,用于配置项 {@code imaping.token.registry.jdbc.dialect}.
     */
    private final String id;

    /**
     * 建表脚本的类路径位置.
     */
    private final String schemaScriptLocation;

    /**
     * {@link java.sql.DatabaseMetaData#getDatabaseProductName()} 可能上报的产品名别名(小写).
     */
    private final Set<String> productAliases;

    /**
     * 建表脚本.
     *
     * @return 类路径下的建表脚本资源
     */
    public Resource getSchemaScript() {
        return new ClassPathResource(schemaScriptLocation);
    }

    /**
     * 限制结果行数的语句片段.
     *
     * <p>默认实现是 {@code LIMIT},对 PostgreSQL / MariaDB / MySQL 通用;
     * 接入只支持 {@code FETCH FIRST} 或 {@code OFFSET ... FETCH NEXT} 的数据库时覆盖本方法即可.</p>
     *
     * @param limit 行数上限
     * @return 追加在 SQL 末尾的方言片段
     */
    public String limitClause(final int limit) {
        return "LIMIT " + Math.max(1, limit);
    }

    /**
     * 按配置值解析方言.
     *
     * @param value 配置值,允许为空或 {@code auto}
     * @return 显式指定时返回对应方言;{@code auto} 或空值返回 {@link Optional#empty()} 表示需要自动识别
     */
    public static Optional<TokenRegistryDialect> fromValue(final String value) {
        final String normalized = StringUtils.trimToEmpty(value).toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || AUTO.equals(normalized)) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(dialect -> dialect.id.equals(normalized) || dialect.productAliases.contains(normalized))
                .findFirst();
    }

    /**
     * 按驱动上报的数据库产品名与版本识别方言.
     *
     * <p>先判断产品名或版本是否包含 {@code mariadb}:MySQL Connector/J 连接 MariaDB 时
     * 产品名仍是 {@code MySQL},只有版本号里带 {@code MariaDB};随后再按产品名别名匹配.</p>
     *
     * @param productName    数据库产品名,例如 {@code PostgreSQL}
     * @param productVersion 数据库产品版本,例如 {@code 10.6.18-MariaDB-log}
     * @return 识别到的方言;不支持时返回 {@link Optional#empty()}
     */
    public static Optional<TokenRegistryDialect> detect(final String productName, final String productVersion) {
        final String name = StringUtils.trimToEmpty(productName).toLowerCase(Locale.ROOT);
        final String version = StringUtils.trimToEmpty(productVersion).toLowerCase(Locale.ROOT);
        if (name.contains(MARIADB.id) || version.contains(MARIADB.id)) {
            return Optional.of(MARIADB);
        }
        return Arrays.stream(values())
                .filter(dialect -> name.contains(dialect.id)
                        || dialect.productAliases.stream().anyMatch(name::contains))
                .findFirst();
    }

    /**
     * 已支持的方言标识,用于构建错误提示.
     *
     * @return 逗号分隔的方言标识
     */
    public static String supportedIds() {
        return Arrays.stream(values())
                .map(TokenRegistryDialect::getId)
                .collect(Collectors.joining(", "));
    }

    @Override
    public String toString() {
        return id;
    }
}
