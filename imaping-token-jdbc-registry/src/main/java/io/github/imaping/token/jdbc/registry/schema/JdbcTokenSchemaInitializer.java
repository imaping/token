package io.github.imaping.token.jdbc.registry.schema;

import io.github.imaping.token.configuration.model.token.JdbcTokenRegistryProperties;
import io.github.imaping.token.configuration.model.token.JdbcTokenSchemaInitializationMode;
import io.github.imaping.token.jdbc.registry.JdbcTokenEntity;
import io.github.imaping.token.jdbc.registry.dialect.JdbcTokenDialectResolver;
import io.github.imaping.token.jdbc.registry.dialect.TokenRegistryDialect;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptException;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 数据库注册表的建表与结构校验器.
 *
 * <p>负责回答"本模块相关的表是否需要创建",并由 {@link JdbcTokenSchemaInitializationMode} 决定:</p>
 * <ul>
 *     <li>{@code CREATE}(默认):表不存在时按识别到的方言执行幂等建表脚本;表已存在时只校验,不改结构;</li>
 *     <li>{@code VALIDATE}:表不存在时启动失败,并提示应执行的脚本;</li>
 *     <li>{@code NONE}:完全不访问表结构,仅记录调试日志.</li>
 * </ul>
 *
 * <p>参照 CAS 的表结构策略:只用建表脚本创建缺失的表与索引,不尝试修改已存在表的列类型或长度;
 * 结构不符时给出明确告警与重建建议,避免"半自动迁移"把数据改坏.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Slf4j
@RequiredArgsConstructor
public class JdbcTokenSchemaInitializer implements InitializingBean {

    /**
     * 表必须包含的列(大写).
     */
    static final List<String> REQUIRED_COLUMNS = List.of(
            "ID", "TOKEN_TYPE", "PRINCIPAL_ID", "CREATION_TIME", "EXPIRATION_TIME",
            "LAST_USED_TIME", "SESSION_FLAG", "ACCESS_TOKEN_ID", "PAYLOAD");

    /**
     * 表必须包含的索引(大写).
     */
    static final List<String> REQUIRED_INDEXES = List.of(
            "IDX_IMAPING_TOKEN_PRINCIPAL", "IDX_IMAPING_TOKEN_ACCESS", "IDX_IMAPING_TOKEN_EXPIRATION");

    /**
     * {@code payload} 列的最小容量,小于该值说明建成了短字符串列,长 Token 会被截断.
     */
    static final long MINIMUM_PAYLOAD_COLUMN_SIZE = 65_535L;

    private static final String[] TABLE_TYPES = {"TABLE"};

    private final DataSource dataSource;

    private final JdbcTokenRegistryProperties properties;

    private final JdbcTokenDialectResolver dialectResolver;

    @Override
    public void afterPropertiesSet() {
        final JdbcTokenSchemaInitializationMode mode = properties.getSchemaInitialization();
        if (mode == null || mode == JdbcTokenSchemaInitializationMode.NONE) {
            log.debug("Token registry schema initialization is disabled; the table [{}] must be created up front",
                    JdbcTokenEntity.TABLE_NAME);
            return;
        }
        final TokenRegistryDialect dialect = dialectResolver.resolve();
        try (Connection connection = dataSource.getConnection()) {
            initialize(connection, dialect, mode);
        } catch (final SQLException e) {
            throw new IllegalStateException("Failed to initialize the token registry schema ["
                    + JdbcTokenEntity.TABLE_NAME + "] for the database dialect [" + dialect.getId() + "]", e);
        }
    }

    private void initialize(final Connection connection,
                            final TokenRegistryDialect dialect,
                            final JdbcTokenSchemaInitializationMode mode) throws SQLException {
        final Optional<TableLocation> table = locateTable(connection);
        if (table.isEmpty()) {
            if (mode == JdbcTokenSchemaInitializationMode.VALIDATE) {
                throw new IllegalStateException("The token registry table [" + JdbcTokenEntity.TABLE_NAME
                        + "] does not exist and the schema initialization mode is VALIDATE; create it with ["
                        + dialect.getSchemaScriptLocation() + "] for the database dialect [" + dialect.getId() + "]");
            }
            createTable(connection, dialect);
            return;
        }
        validateTable(connection, table.get(), dialect, mode);
    }

    private void createTable(final Connection connection, final TokenRegistryDialect dialect) {
        final Resource script = dialect.getSchemaScript();
        if (!script.exists()) {
            throw new IllegalStateException("The schema script [" + dialect.getSchemaScriptLocation()
                    + "] for the database dialect [" + dialect.getId() + "] is missing from the classpath");
        }
        log.info("Token registry table [{}] is missing; creating it from [{}] for the database dialect [{}]",
                JdbcTokenEntity.TABLE_NAME, dialect.getSchemaScriptLocation(), dialect.getId());
        executeScript(connection, script);
        log.info("Token registry table [{}] has been created for the database dialect [{}]",
                JdbcTokenEntity.TABLE_NAME, dialect.getId());
    }

    /**
     * 执行建表脚本.
     *
     * <p>PostgreSQL 的 DDL 在事务内生效,连接关闭未提交会回滚,因此这里显式提交;
     * 执行前后恢复连接的 {@code autoCommit} 状态,避免污染连接池中的连接.</p>
     */
    private static void executeScript(final Connection connection, final Resource script) {
        boolean autoCommit = true;
        try {
            autoCommit = connection.getAutoCommit();
            if (autoCommit) {
                connection.setAutoCommit(false);
            }
            ScriptUtils.executeSqlScript(connection, new EncodedResource(script, StandardCharsets.UTF_8));
            connection.commit();
        } catch (final SQLException | ScriptException e) {
            rollbackQuietly(connection);
            throw new IllegalStateException("Failed to execute the token registry schema script ["
                    + script.getDescription() + "]", e);
        } finally {
            restoreAutoCommit(connection, autoCommit);
        }
    }

    private void validateTable(final Connection connection,
                               final TableLocation location,
                               final TokenRegistryDialect dialect,
                               final JdbcTokenSchemaInitializationMode mode) {
        final String tableName = location.tableName();
        final Optional<Map<String, Long>> metadata = readColumns(connection, location);
        if (metadata.isEmpty()) {
            log.debug("Unable to read the column metadata of table [{}]; skipping the structure check", tableName);
            return;
        }
        final Map<String, Long> columns = metadata.get();
        final List<String> missingColumns = REQUIRED_COLUMNS.stream()
                .filter(column -> !columns.containsKey(column))
                .toList();
        if (!missingColumns.isEmpty()) {
            final String message = "Token registry table [" + tableName
                    + "] does not match the expected layout of the database dialect [" + dialect.getId()
                    + "]; missing column(s) " + missingColumns
                    + ". Start with a clean table and let the module create it from ["
                    + dialect.getSchemaScriptLocation() + "], or apply the same structure manually.";
            if (mode == JdbcTokenSchemaInitializationMode.VALIDATE) {
                throw new IllegalStateException(message);
            }
            log.warn("{} Token operations may fail until then.", message);
            return;
        }
        log.info("Token registry table [{}] already exists and matches the expected layout of the database dialect [{}]",
                tableName, dialect.getId());
        warnOnShortPayloadColumn(tableName, columns);
        warnOnMissingIndexes(connection, location);
    }

    private static void warnOnShortPayloadColumn(final String tableName, final Map<String, Long> columns) {
        final Long payloadSize = columns.get("PAYLOAD");
        if (payloadSize != null && payloadSize > 0 && payloadSize < MINIMUM_PAYLOAD_COLUMN_SIZE) {
            log.warn("Column [payload] of the token registry table [{}] can store only [{}] characters; "
                            + "the token JSON payload may be truncated. Use a TEXT/JSON column type instead.",
                    tableName, payloadSize);
        }
    }

    private void warnOnMissingIndexes(final Connection connection, final TableLocation location) {
        final String tableName = location.tableName();
        final Set<String> indexes = readIndexes(connection, location);
        if (indexes.isEmpty()) {
            log.debug("Unable to read the index metadata of table [{}]; skipping the index check", tableName);
            return;
        }
        final List<String> missingIndexes = REQUIRED_INDEXES.stream()
                .filter(index -> !indexes.contains(index))
                .toList();
        if (!missingIndexes.isEmpty()) {
            log.warn("Token registry table [{}] is missing index(es) {}; lookups by principal, refresh token "
                            + "reversal and the expiration based cleaner will degrade to full scans. "
                            + "Create them from the dialect schema script or manually.",
                    tableName, missingIndexes);
        }
    }

    /**
     * 在当前连接作用域内定位注册表.
     *
     * <p>优先按连接的 {@code (catalog, schema)} 精确定位;仅当两者均非空时才退化为单维度
     * {@code (null, schema)} / {@code (catalog, null)} 以兼容不同驱动语义,
     * 绝不放宽到 {@code (null, null)},避免把同实例其他库/schema 中的同名表误判为当前库已建表.</p>
     */
    private Optional<TableLocation> locateTable(final Connection connection) throws SQLException {
        final DatabaseMetaData metaData = connection.getMetaData();
        final String catalog = catalogOf(connection);
        final String schema = schemaOf(connection);
        final Set<String> candidates = new LinkedHashSet<>(List.of(
                JdbcTokenEntity.TABLE_NAME,
                JdbcTokenEntity.TABLE_NAME.toLowerCase(Locale.ROOT),
                JdbcTokenEntity.TABLE_NAME.toUpperCase(Locale.ROOT)));
        for (final MetadataScope scope : metadataScopes(catalog, schema)) {
            for (final String candidate : candidates) {
                if (tableExists(metaData, candidate, scope.catalog(), scope.schema())) {
                    return Optional.of(new TableLocation(scope.catalog(), scope.schema(), candidate));
                }
            }
        }
        return Optional.empty();
    }

    private static List<MetadataScope> metadataScopes(final String catalog, final String schema) {
        final List<MetadataScope> scopes = new ArrayList<>(3);
        scopes.add(new MetadataScope(catalog, schema));
        if (catalog != null && schema != null) {
            scopes.add(new MetadataScope(null, schema));
            scopes.add(new MetadataScope(catalog, null));
        }
        return scopes;
    }

    private static boolean tableExists(final DatabaseMetaData metaData,
                                       final String tableName,
                                       final String catalog,
                                       final String schema) throws SQLException {
        try (ResultSet resultSet = metaData.getTables(catalog, schema, tableName, TABLE_TYPES)) {
            return resultSet.next();
        }
    }

    private Optional<Map<String, Long>> readColumns(final Connection connection, final TableLocation location) {
        try {
            final DatabaseMetaData metaData = connection.getMetaData();
            final Map<String, Long> columns = readColumns(metaData, location.catalog(), location.schema(), location.tableName());
            return columns.isEmpty() ? Optional.empty() : Optional.of(columns);
        } catch (final SQLException e) {
            log.debug("Unable to read the column metadata of table [{}]", location.tableName(), e);
            return Optional.empty();
        }
    }

    private static Map<String, Long> readColumns(final DatabaseMetaData metaData,
                                                 final String catalog,
                                                 final String schema,
                                                 final String tableName) throws SQLException {
        final Map<String, Long> columns = new LinkedHashMap<>();
        try (ResultSet resultSet = metaData.getColumns(catalog, schema, tableName, null)) {
            while (resultSet.next()) {
                final String name = resultSet.getString("COLUMN_NAME");
                final long size = resultSet.getLong("COLUMN_SIZE");
                if (name != null) {
                    columns.put(name.toUpperCase(Locale.ROOT), resultSet.wasNull() ? 0L : size);
                }
            }
        }
        return columns;
    }

    private static Set<String> readIndexes(final Connection connection, final TableLocation location) {
        final Set<String> indexes = new TreeSet<>();
        try {
            final DatabaseMetaData metaData = connection.getMetaData();
            collectIndexes(metaData, location.catalog(), location.schema(), location.tableName(), indexes);
        } catch (final SQLException e) {
            log.debug("Unable to read the index metadata of table [{}]", location.tableName(), e);
            return Set.of();
        }
        return indexes;
    }

    private record MetadataScope(String catalog, String schema) {
    }

    private record TableLocation(String catalog, String schema, String tableName) {
    }

    private static void collectIndexes(final DatabaseMetaData metaData,
                                       final String catalog,
                                       final String schema,
                                       final String tableName,
                                       final Set<String> indexes) throws SQLException {
        try (ResultSet resultSet = metaData.getIndexInfo(catalog, schema, tableName, false, true)) {
            while (resultSet.next()) {
                final String name = resultSet.getString("INDEX_NAME");
                if (name != null) {
                    indexes.add(name.toUpperCase(Locale.ROOT));
                }
            }
        }
    }

    private static String catalogOf(final Connection connection) {
        try {
            return connection.getCatalog();
        } catch (final SQLException e) {
            log.debug("Unable to read the catalog of the database connection", e);
            return null;
        }
    }

    private static String schemaOf(final Connection connection) {
        try {
            return connection.getSchema();
        } catch (final SQLException | AbstractMethodError e) {
            log.debug("Unable to read the schema of the database connection", e);
            return null;
        }
    }

    private static void rollbackQuietly(final Connection connection) {
        try {
            connection.rollback();
        } catch (final SQLException e) {
            log.debug("Failed to roll back the token registry schema script transaction", e);
        }
    }

    private static void restoreAutoCommit(final Connection connection, final boolean autoCommit) {
        try {
            if (connection.getAutoCommit() != autoCommit) {
                connection.setAutoCommit(autoCommit);
            }
        } catch (final SQLException e) {
            log.warn("Failed to restore the auto-commit mode of the connection used by the token registry schema initializer", e);
        }
    }
}
