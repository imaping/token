package io.github.imaping.token.jdbc.registry;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.imaping.token.api.expiration.ExpirationPolicy;
import io.github.imaping.token.api.model.DefaultRefreshToken;
import io.github.imaping.token.api.model.RefreshToken;
import io.github.imaping.token.api.model.TimeoutAccessToken;
import io.github.imaping.token.api.model.Token;
import io.github.imaping.token.api.registry.AbstractTokenRegistry;
import io.github.imaping.token.configuration.model.token.JdbcTokenRegistryProperties;
import io.github.imaping.token.jdbc.registry.dialect.JdbcTokenDialectResolver;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.NestedTransactionNotSupportedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * 基于关系型数据库的 Token 注册表实现.
 *
 * <p>存储模型为"JSON 载荷 + 冗余索引列",完整 Token 由 {@link TokenJsonTypeHandler}
 * 序列化进 {@code payload} 列,其余列只承担筛选与索引职责.</p>
 *
 * <p>方言约定:分批读取与批量删除的限量语句由 {@link JdbcTokenDialectResolver} 按数据库方言生成,
 * 已覆盖 PostgreSQL / MariaDB / MySQL;其他数据库只需在 {@link io.github.imaping.token.jdbc.registry.dialect.TokenRegistryDialect}
 * 中补充常量与建表脚本,必要时覆盖限量语法.</p>
 *
 * <p>全量读取采用主键游标分批,不做条数截断;过期清理优先走 {@code expiration_time} 索引,
 * 并按周期做全量语义复核.</p>
 *
 * <p>写入策略:{@code updateToken} 会覆盖持久化行。为降低写放量,调用侧应限制写回频率
 * (参见 {@code imaping.token.access-token.usage-write-interval}).</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Slf4j
public class JdbcTokenRegistry extends AbstractTokenRegistry {

    /**
     * 会话类 Token 的标记值.
     */
    static final int SESSION_FLAG = 1;

    /**
     * 非会话类 Token 的标记值.
     */
    static final int NON_SESSION_FLAG = 0;

    private final TokenRegistryMapper tokenRegistryMapper;

    private final JdbcTokenRegistryProperties properties;

    private final JdbcTokenDialectResolver dialectResolver;

    private final TransactionTemplate nestedInsertTransactionTemplate;

    public JdbcTokenRegistry(final TokenRegistryMapper tokenRegistryMapper,
                             final JdbcTokenRegistryProperties properties,
                             final JdbcTokenDialectResolver dialectResolver) {
        this(tokenRegistryMapper, properties, dialectResolver, null);
    }

    public JdbcTokenRegistry(final TokenRegistryMapper tokenRegistryMapper,
                             final JdbcTokenRegistryProperties properties,
                             final JdbcTokenDialectResolver dialectResolver,
                             final PlatformTransactionManager transactionManager) {
        this.tokenRegistryMapper = tokenRegistryMapper;
        this.properties = properties;
        this.dialectResolver = dialectResolver;
        this.nestedInsertTransactionTemplate = createNestedTransactionTemplate(transactionManager);
    }

    @Override
    protected void addTokentInternal(final Token token) {
        insertOrUpdateToken(token);
    }

    @Override
    public Token updateToken(final Token token) {
        updateOrInsertToken(token);
        return token;
    }

    @Override
    public Token getToken(final String tokenId, final Predicate<Token> predicate) {
        final String normalizedId = StringUtils.trimToNull(tokenId);
        if (normalizedId == null) {
            return null;
        }
        final JdbcTokenEntity entity = tokenRegistryMapper.selectById(normalizedId);
        if (entity == null) {
            log.debug("Token [{}] could not be found in the database registry", normalizedId);
            return null;
        }
        final Token token = entity.getPayload();
        if (token == null) {
            log.warn("Token [{}] payload is missing; removing the corrupted row from the database registry", normalizedId);
            tokenRegistryMapper.deleteById(normalizedId);
            return null;
        }
        return predicate.test(token) ? token : null;
    }

    @Override
    public long deleteSingleToken(final String tokenId) {
        final String normalizedId = StringUtils.trimToNull(tokenId);
        if (normalizedId == null) {
            return 0L;
        }
        return tokenRegistryMapper.deleteById(normalizedId);
    }

    @Override
    public long deleteAll() {
        log.warn("Deleting all tokens from the database registry [{}]", JdbcTokenEntity.TABLE_NAME);
        return tokenRegistryMapper.delete(Wrappers.<JdbcTokenEntity>emptyWrapper());
    }

    @Override
    public Collection<? extends Token> getTokens() {
        return stream().toList();
    }

    /**
     * 按主键游标分批读取全部 Token.
     *
     * <p>既不一次性加载全表,也不做条数截断;调用方负责关闭返回的流.</p>
     */
    @Override
    public Stream<? extends Token> stream() {
        return StreamSupport.stream(
                        Spliterators.spliteratorUnknownSize(new TokenBatchIterator(),
                                Spliterator.ORDERED | Spliterator.NONNULL),
                        false)
                .map(JdbcTokenEntity::getPayload)
                .filter(Objects::nonNull);
    }

    @Override
    public long sessionCount() {
        final Long count = tokenRegistryMapper.selectCount(new LambdaQueryWrapper<JdbcTokenEntity>()
                .eq(JdbcTokenEntity::getSessionFlag, SESSION_FLAG)
                .and(w -> w.isNull(JdbcTokenEntity::getExpirationTime)
                        .or(o -> o.gt(JdbcTokenEntity::getExpirationTime, now()))));
        return count == null ? 0L : count;
    }

    @Override
    public long countSessionsFor(final String principalId) {
        if (StringUtils.isBlank(principalId)) {
            return 0L;
        }
        final Long count = tokenRegistryMapper.selectCount(new LambdaQueryWrapper<JdbcTokenEntity>()
                .eq(JdbcTokenEntity::getPrincipalId, principalId)
                .eq(JdbcTokenEntity::getSessionFlag, SESSION_FLAG)
                .and(w -> w.isNull(JdbcTokenEntity::getExpirationTime)
                        .or(o -> o.gt(JdbcTokenEntity::getExpirationTime, now()))));
        return count == null ? 0L : count;
    }

    @Override
    public Stream<? extends Token> getTokensFor(final String principalId) {
        if (StringUtils.isBlank(principalId)) {
            return Stream.empty();
        }
        return selectTokensFor(principalId, false).stream()
                .map(JdbcTokenEntity::getPayload)
                .filter(Objects::nonNull)
                .filter(token -> !token.isExpired())
                .filter(token -> principalId.equals(getPrincipalIdFrom(token)));
    }

    @Override
    public Stream<? extends Token> getSessionsFor(final String principalId) {
        if (StringUtils.isBlank(principalId)) {
            return Stream.empty();
        }
        return selectTokensFor(principalId, true).stream()
                .map(JdbcTokenEntity::getPayload)
                .filter(Objects::nonNull)
                .filter(TimeoutAccessToken.class::isInstance)
                .filter(token -> !token.isExpired())
                .filter(token -> principalId.equals(getPrincipalIdFrom(token)));
    }

    /**
     * 按 access token 反查并删除关联的 refresh token.
     *
     * <p>走 {@code access_token_id} 索引,避免像通用实现那样遍历整个注册表.</p>
     *
     * @param accessTokenId access token 标识
     * @return 删除的 refresh token 数量
     */
    @Override
    public int deleteRefreshTokensFor(final String accessTokenId) {
        final String normalizedId = StringUtils.trimToNull(accessTokenId);
        if (normalizedId == null) {
            return 0;
        }
        final List<JdbcTokenEntity> refreshTokens = tokenRegistryMapper.selectList(
                new LambdaQueryWrapper<JdbcTokenEntity>()
                        .select(JdbcTokenEntity::getId)
                        .eq(JdbcTokenEntity::getAccessTokenId, normalizedId));
        if (refreshTokens.isEmpty()) {
            return 0;
        }
        final List<String> refreshTokenIds = refreshTokens.stream()
                .map(JdbcTokenEntity::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        if (refreshTokenIds.isEmpty()) {
            return 0;
        }
        return tokenRegistryMapper.deleteByIds(refreshTokenIds);
    }

    /**
     * 按主体标识直接查询并删除关联的 refresh token，可选排除某个仍需保留的 access token 对应的 refresh token。
     *
     * <p>走 {@code principal_id} 索引并仅筛选 {@code access_token_id IS NOT NULL} 的 refresh token 行，
     * 避免遗漏其关联 access token 早已过期的残留 refresh token。</p>
     *
     * @param principalId          主体标识
     * @param excludeAccessTokenId 需要排除保留的 access token 标识，可为 {@code null}
     * @return 删除的 refresh token 数量
     */
    @Override
    public int deleteRefreshTokensForPrincipal(final String principalId, final String excludeAccessTokenId) {
        final String normalizedPrincipalId = StringUtils.trimToNull(principalId);
        if (normalizedPrincipalId == null) {
            return 0;
        }
        final String normalizedExclude = StringUtils.trimToNull(excludeAccessTokenId);
        final LambdaQueryWrapper<JdbcTokenEntity> wrapper = new LambdaQueryWrapper<JdbcTokenEntity>()
                .select(JdbcTokenEntity::getId)
                .eq(JdbcTokenEntity::getPrincipalId, normalizedPrincipalId)
                .and(w -> w.isNotNull(JdbcTokenEntity::getAccessTokenId)
                        .or()
                        .eq(JdbcTokenEntity::getTokenType, DefaultRefreshToken.class.getName()));
        if (normalizedExclude != null) {
            wrapper.and(w -> w.isNull(JdbcTokenEntity::getAccessTokenId)
                    .or()
                    .ne(JdbcTokenEntity::getAccessTokenId, normalizedExclude));
        }
        final List<JdbcTokenEntity> refreshTokens = tokenRegistryMapper.selectList(wrapper);
        if (refreshTokens.isEmpty()) {
            return 0;
        }
        final List<String> refreshTokenIds = refreshTokens.stream()
                .map(JdbcTokenEntity::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        if (refreshTokenIds.isEmpty()) {
            return 0;
        }
        return tokenRegistryMapper.deleteByIds(refreshTokenIds);
    }

    /**
     * 按批删除已过期 Token,供 {@link JdbcTokenRegistryCleaner} 使用.
     *
     * <p>依赖 {@code expiration_time} 索引做候选筛选,再以 Token 自身的判定为准,
     * 避免把仅被 {@code markTokenExpired()} 标记、但时间未到的 Token 误删.</p>
     *
     * @param batchSize 单批上限
     * @return 实际删除条数
     */
    public int deleteExpiredBatch(final int batchSize) {
        final int limit = Math.max(1, batchSize);
        final List<JdbcTokenEntity> candidates = tokenRegistryMapper.selectList(
                new LambdaQueryWrapper<JdbcTokenEntity>()
                        .select(JdbcTokenEntity::getId, JdbcTokenEntity::getExpirationTime, JdbcTokenEntity::getPayload)
                        .isNotNull(JdbcTokenEntity::getExpirationTime)
                        .lt(JdbcTokenEntity::getExpirationTime, now())
                        .orderByAsc(JdbcTokenEntity::getExpirationTime)
                        .last(dialectResolver.limitClause(limit)));
        if (candidates.isEmpty()) {
            return 0;
        }
        final List<String> expiredIds = candidates.stream()
                .filter(entity -> entity.getPayload() == null || entity.getPayload().isExpired())
                .map(JdbcTokenEntity::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        if (expiredIds.isEmpty()) {
            log.debug("Found [{}] expiration candidates but none of them is expired by token semantics", candidates.size());
            return 0;
        }
        return tokenRegistryMapper.deleteByIds(expiredIds);
    }

    /**
     * 按 {@code expiration_time} 索引游标分批删除所有已过期 Token,供 {@link JdbcTokenRegistryCleaner} 使用.
     *
     * <p>通过 {@code (expiration_time, id)} 键集游标向后推进,即使存在少量时间已到但语义尚未过期的行,
     * 也不会卡住或提前中断后续过期行的清理.</p>
     *
     * @param batchSize 单批上限
     * @return 实际删除条数
     */
    public int deleteExpiredByTime(final int batchSize) {
        final int limit = Math.max(1, batchSize);
        final LocalDateTime cutoff = now();
        LocalDateTime lastExpirationTime = null;
        String lastId = null;
        int totalDeleted = 0;
        while (true) {
            final LambdaQueryWrapper<JdbcTokenEntity> wrapper = new LambdaQueryWrapper<JdbcTokenEntity>()
                    .select(JdbcTokenEntity::getId, JdbcTokenEntity::getExpirationTime, JdbcTokenEntity::getPayload)
                    .isNotNull(JdbcTokenEntity::getExpirationTime)
                    .lt(JdbcTokenEntity::getExpirationTime, cutoff);
            if (lastExpirationTime != null && lastId != null) {
                final LocalDateTime cursorTime = lastExpirationTime;
                final String cursorId = lastId;
                wrapper.and(w -> w.gt(JdbcTokenEntity::getExpirationTime, cursorTime)
                        .or(o -> o.eq(JdbcTokenEntity::getExpirationTime, cursorTime)
                                .gt(JdbcTokenEntity::getId, cursorId)));
            }
            wrapper.orderByAsc(JdbcTokenEntity::getExpirationTime)
                    .orderByAsc(JdbcTokenEntity::getId)
                    .last(dialectResolver.limitClause(limit));
            final List<JdbcTokenEntity> candidates = tokenRegistryMapper.selectList(wrapper);
            if (candidates.isEmpty()) {
                break;
            }
            final List<String> expiredIds = candidates.stream()
                    .filter(entity -> entity.getPayload() == null || entity.getPayload().isExpired())
                    .map(JdbcTokenEntity::getId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
            if (!expiredIds.isEmpty()) {
                totalDeleted += tokenRegistryMapper.deleteByIds(expiredIds);
            } else {
                log.debug("Found [{}] expiration candidates but none of them is expired by token semantics", candidates.size());
            }
            if (candidates.size() < limit) {
                break;
            }
            final JdbcTokenEntity tail = candidates.get(candidates.size() - 1);
            lastExpirationTime = tail.getExpirationTime();
            lastId = tail.getId();
            if (lastExpirationTime == null || lastId == null) {
                break;
            }
        }
        return totalDeleted;
    }

    private void insertOrUpdateToken(final Token token) {
        final JdbcTokenEntity entity = toEntity(token);
        try {
            insertWithSavepoint(entity);
        } catch (final DuplicateKeyException e) {
            log.debug("Token [{}] already exists, falling back to update", token.getId());
            tokenRegistryMapper.updateById(entity);
        }
    }

    private void updateOrInsertToken(final Token token) {
        final JdbcTokenEntity entity = toEntity(token);
        final int updated = tokenRegistryMapper.updateById(entity);
        if (updated > 0) {
            return;
        }
        try {
            insertWithSavepoint(entity);
        } catch (final DuplicateKeyException e) {
            log.debug("Token [{}] was inserted concurrently, falling back to update", token.getId());
            tokenRegistryMapper.updateById(entity);
        }
    }

    /**
     * 在外层活跃事务中通过嵌套保存点 (SAVEPOINT) 执行插入,
     * 防止 PostgreSQL 在唯一键冲突后把整个外层事务标记为 aborted (25P02).
     * 若当前事务管理器不支持嵌套保存点 (例如 JPA/JTA),则降级为直接插入.
     */
    private void insertWithSavepoint(final JdbcTokenEntity entity) {
        if (nestedInsertTransactionTemplate != null && TransactionSynchronizationManager.isActualTransactionActive()) {
            try {
                nestedInsertTransactionTemplate.executeWithoutResult(status -> tokenRegistryMapper.insert(entity));
                return;
            } catch (final NestedTransactionNotSupportedException e) {
                log.debug("Nested savepoint is not supported by the active transaction manager; falling back to direct insert", e);
            }
        }
        tokenRegistryMapper.insert(entity);
    }

    private static TransactionTemplate createNestedTransactionTemplate(final PlatformTransactionManager transactionManager) {
        if (transactionManager == null) {
            return null;
        }
        if (transactionManager instanceof AbstractPlatformTransactionManager abstractManager
                && !abstractManager.isNestedTransactionAllowed()) {
            return null;
        }
        final TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        return template;
    }

    private List<JdbcTokenEntity> selectTokensFor(final String principalId, final boolean sessionsOnly) {
        final LambdaQueryWrapper<JdbcTokenEntity> wrapper = new LambdaQueryWrapper<JdbcTokenEntity>()
                .select(JdbcTokenEntity::getId, JdbcTokenEntity::getPayload)
                .eq(JdbcTokenEntity::getPrincipalId, principalId);
        if (sessionsOnly) {
            wrapper.eq(JdbcTokenEntity::getSessionFlag, SESSION_FLAG);
        }
        wrapper.and(w -> w.isNull(JdbcTokenEntity::getExpirationTime)
                .or(o -> o.gt(JdbcTokenEntity::getExpirationTime, now())));
        return tokenRegistryMapper.selectList(wrapper);
    }

    /**
     * 全量语义复核:按主键游标分批扫描全部行,删除 Token 自身判定为过期或载荷损坏的行.
     *
     * <p>用于捕获“按 {@code expiration_time} 尚未到期、但已被显式标记过期”以及无法反序列化的行,
     * 扫描过程中按 {@code batchSize} 边扫边删,保持常数内存占用.</p>
     *
     * @param batchSize 单批删除大小
     * @return 实际删除条数
     */
    public int deleteExpiredBySemantics(final int batchSize) {
        final int limit = Math.max(1, batchSize);
        final List<String> expiredBatch = new ArrayList<>(limit);
        final TokenBatchIterator iterator = new TokenBatchIterator();
        int deleted = 0;
        while (iterator.hasNext()) {
            final JdbcTokenEntity entity = iterator.next();
            final Token payload = entity.getPayload();
            if ((payload == null || payload.isExpired()) && entity.getId() != null) {
                expiredBatch.add(entity.getId());
                if (expiredBatch.size() >= limit) {
                    deleted += tokenRegistryMapper.deleteByIds(List.copyOf(expiredBatch));
                    expiredBatch.clear();
                }
            }
        }
        if (!expiredBatch.isEmpty()) {
            deleted += tokenRegistryMapper.deleteByIds(List.copyOf(expiredBatch));
        }
        return deleted;
    }

    /**
     * 以主键为游标的分批迭代器,避免全表一次性加载.
     */
    private final class TokenBatchIterator implements Iterator<JdbcTokenEntity> {

        private final int limit = Math.max(1, properties.getBatchSize());

        private Iterator<JdbcTokenEntity> currentBatch = Collections.emptyIterator();

        private String lastId;

        @Override
        public boolean hasNext() {
            while (!currentBatch.hasNext()) {
                currentBatch = nextBatch().iterator();
                if (!currentBatch.hasNext()) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public JdbcTokenEntity next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            final JdbcTokenEntity entity = currentBatch.next();
            lastId = entity.getId();
            return entity;
        }

        private List<JdbcTokenEntity> nextBatch() {
            final LambdaQueryWrapper<JdbcTokenEntity> wrapper = new LambdaQueryWrapper<JdbcTokenEntity>()
                    .select(JdbcTokenEntity::getId, JdbcTokenEntity::getPayload);
            if (lastId != null) {
                wrapper.gt(JdbcTokenEntity::getId, lastId);
            }
            wrapper.orderByAsc(JdbcTokenEntity::getId).last(dialectResolver.limitClause(limit));
            return tokenRegistryMapper.selectList(wrapper);
        }
    }

    private JdbcTokenEntity toEntity(final Token token) {
        final String principalId = StringUtils.trimToNull(getPrincipalIdFrom(token));
        final LocalDateTime creationTime = toUtc(token.getCreationTime());
        final LocalDateTime lastUsedTime = toUtc(token.getLastTimeUsed());
        return new JdbcTokenEntity()
                .setId(token.getId())
                .setTokenType(token.getClass().getName())
                .setPrincipalId(principalId)
                .setCreationTime(creationTime)
                .setExpirationTime(resolveExpirationTime(token, creationTime, lastUsedTime))
                .setLastUsedTime(lastUsedTime)
                .setSessionFlag(token instanceof TimeoutAccessToken ? SESSION_FLAG : NON_SESSION_FLAG)
                .setAccessTokenId(resolveAccessTokenId(token))
                .setPayload(token);
    }

    private static String resolveAccessTokenId(final Token token) {
        return token instanceof RefreshToken refreshToken
                ? StringUtils.trimToNull(refreshToken.getAccessTokenId())
                : null;
    }

    private static LocalDateTime resolveExpirationTime(final Token token,
                                                       final LocalDateTime creationTime,
                                                       final LocalDateTime lastUsedTime) {
        final ExpirationPolicy policy = token.getExpirationPolicy();
        if (policy == null) {
            return null;
        }
        final long timeToLive = nonNegative(policy.getTimeToLive());
        final long timeToIdle = nonNegative(policy.getTimeToIdle());
        final LocalDateTime ttlExpiry = timeToLive > 0 && creationTime != null
                ? creationTime.plusSeconds(timeToLive)
                : null;
        final LocalDateTime idleBase = lastUsedTime != null ? lastUsedTime : creationTime;
        final LocalDateTime idleExpiry = timeToIdle > 0 && idleBase != null
                ? idleBase.plusSeconds(timeToIdle)
                : null;
        LocalDateTime resolved;
        if (ttlExpiry != null && idleExpiry != null) {
            resolved = ttlExpiry.isBefore(idleExpiry) ? ttlExpiry : idleExpiry;
        } else {
            resolved = ttlExpiry != null ? ttlExpiry : idleExpiry;
        }
        if (token instanceof RefreshToken refreshToken && refreshToken.getAbsoluteExpirationTime() != null) {
            final LocalDateTime absoluteExpiry = toUtc(refreshToken.getAbsoluteExpirationTime());
            if (resolved == null || (absoluteExpiry != null && absoluteExpiry.isBefore(resolved))) {
                resolved = absoluteExpiry;
            }
        }
        return resolved;
    }

    private static long nonNegative(final Long value) {
        return value == null || value < 0 ? 0L : value;
    }

    private static LocalDateTime toUtc(final ZonedDateTime value) {
        return value == null ? null : value.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
