package io.github.imaping.token.jdbc.registry.dialect;

import io.github.imaping.token.configuration.model.token.JdbcTokenRegistryProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 数据库方言解析器.
 *
 * <p>解析顺序:显式配置 {@code imaping.token.registry.jdbc.dialect} 优先,其次读取
 * {@link DatabaseMetaData} 的产品名与版本自动识别;解析结果(包含"未能识别")在实例内缓存,
 * 最多访问一次数据库.</p>
 *
 * <p>提供两种强度:</p>
 * <ul>
 *     <li>{@link #resolve()} 严格模式,识别失败即抛异常,用于执行 DDL 的场景(不认识方言就不能建表);</li>
 *     <li>{@link #resolveQuietly()} / {@link #limitClause(int)} 宽松模式,识别失败回退到通用 {@code LIMIT}
 *     语法并只告警一次,用于日常读写,避免仅有方言识别差异就阻断既有部署.</li>
 * </ul>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Slf4j
@RequiredArgsConstructor
public class JdbcTokenDialectResolver {

    /**
     * 通用限量语句片段,未知方言时使用.
     */
    static final String FALLBACK_LIMIT_CLAUSE = "LIMIT ";

    private final DataSource dataSource;

    private final JdbcTokenRegistryProperties properties;

    /**
     * 解析结果缓存;{@code null} 表示尚未解析,{@link Optional#empty()} 表示已解析但未能识别.
     */
    private final AtomicReference<Optional<TokenRegistryDialect>> resolution = new AtomicReference<>();

    private final AtomicBoolean fallbackWarned = new AtomicBoolean();

    /**
     * 解析当前数据源的方言,识别失败即抛异常并保留原始错误原因.
     *
     * @return 方言
     * @throws IllegalStateException 数据库不受支持、配置值非法或元信息读取失败
     */
    public TokenRegistryDialect resolve() {
        final Optional<TokenRegistryDialect> cached = resolution.get();
        if (cached != null && cached.isPresent()) {
            return cached.get();
        }
        try {
            final TokenRegistryDialect dialect = detect();
            cache(Optional.of(dialect));
            return dialect;
        } catch (final RuntimeException e) {
            if (!isTransientFailure(e)) {
                cache(Optional.empty());
            }
            throw e;
        }
    }

    /**
     * 解析当前数据源的方言,识别失败时返回空,并只告警一次.
     *
     * <p>若失败原因为瞬时数据库访问异常 ({@link SQLException}),不永久缓存失败结果,
     * 以便数据库恢复后能够重新识别方言.</p>
     *
     * @return 方言
     */
    public Optional<TokenRegistryDialect> resolveQuietly() {
        final Optional<TokenRegistryDialect> cached = resolution.get();
        if (cached != null) {
            return cached;
        }
        // 首次解析允许并发重复执行,结果一致且幂等.
        final Optional<TokenRegistryDialect> resolved;
        try {
            resolved = Optional.of(detect());
        } catch (final RuntimeException e) {
            if (fallbackWarned.compareAndSet(false, true)) {
                log.warn("Unable to determine the database dialect for the token registry; "
                        + "falling back to the generic LIMIT clause. Cause: {}", e.getMessage());
                log.debug("Database dialect resolution failure", e);
            }
            return isTransientFailure(e) ? Optional.empty() : cache(Optional.empty());
        }
        return cache(resolved);
    }

    private static boolean isTransientFailure(final Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof SQLException) {
                return true;
            }
        }
        return false;
    }

    /**
     * 构建限量语句片段.
     *
     * @param limit 行数上限
     * @return 方言对应的语句片段
     */
    public String limitClause(final int limit) {
        final int size = Math.max(1, limit);
        return resolveQuietly()
                .map(dialect -> dialect.limitClause(size))
                .orElseGet(() -> FALLBACK_LIMIT_CLAUSE + size);
    }

    private Optional<TokenRegistryDialect> cache(final Optional<TokenRegistryDialect> resolved) {
        resolution.compareAndSet(null, resolved);
        return resolution.get();
    }

    private TokenRegistryDialect detect() {
        final String configuredValue = StringUtils.trimToEmpty(properties.getDialect());
        final Optional<TokenRegistryDialect> configured = TokenRegistryDialect.fromValue(configuredValue);
        if (configured.isPresent()) {
            log.debug("Using the configured database dialect [{}] for the token registry", configured.get().getId());
            return configured.get();
        }
        if (!configuredValue.isEmpty() && !TokenRegistryDialect.AUTO.equalsIgnoreCase(configuredValue)) {
            throw new IllegalStateException("Unsupported token registry dialect [" + configuredValue
                    + "]; supported values are [" + TokenRegistryDialect.supportedIds() + "] and ["
                    + TokenRegistryDialect.AUTO + "] for automatic detection.");
        }
        try (Connection connection = dataSource.getConnection()) {
            final DatabaseMetaData metaData = connection.getMetaData();
            final String productName = metaData.getDatabaseProductName();
            final String productVersion = metaData.getDatabaseProductVersion();
            final TokenRegistryDialect dialect = TokenRegistryDialect.detect(productName, productVersion)
                    .orElseThrow(() -> new IllegalStateException("Unsupported database [" + productName + " "
                            + productVersion + "]; supported dialects are ["
                            + TokenRegistryDialect.supportedIds() + "]"));
            log.info("Detected database [{} {}] as the token registry dialect [{}]",
                    productName, productVersion, dialect.getId());
            return dialect;
        } catch (final SQLException e) {
            throw new IllegalStateException("Failed to read the database metadata to resolve the token registry dialect", e);
        }
    }
}
