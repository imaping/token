package io.github.imaping.token.jdbc.registry;

import io.github.imaping.token.api.lock.LockRepository;
import io.github.imaping.token.api.model.Token;
import io.github.imaping.token.api.registry.TokenRegistryCleaner;
import io.github.imaping.token.configuration.model.token.JdbcTokenRegistryProperties;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 数据库注册表的清理器.
 *
 * <p>主流程按 {@code expiration_time} 索引分批删除过期行,不遍历全表;
 * 每执行 {@code full-scan-interval} 次后额外做一次全量语义复核,
 * 用于捕获“按时间尚未到期、但已被显式标记过期”的 Token.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Slf4j
public class JdbcTokenRegistryCleaner implements TokenRegistryCleaner {

    private static final String CLEAN_LOCK_KEY = "jdbc-token-registry-cleaner";

    private final JdbcTokenRegistry tokenRegistry;

    private final JdbcTokenRegistryProperties properties;

    private final LockRepository lockRepository;

    private final AtomicLong runs = new AtomicLong();

    public JdbcTokenRegistryCleaner(final JdbcTokenRegistry tokenRegistry,
                                    final JdbcTokenRegistryProperties properties) {
        this(tokenRegistry, properties, LockRepository.noOp());
    }

    public JdbcTokenRegistryCleaner(final JdbcTokenRegistry tokenRegistry,
                                    final JdbcTokenRegistryProperties properties,
                                    final LockRepository lockRepository) {
        this.tokenRegistry = tokenRegistry;
        this.properties = properties;
        this.lockRepository = lockRepository == null ? LockRepository.noOp() : lockRepository;
    }

    @Override
    public int clean() {
        return lockRepository.execute(CLEAN_LOCK_KEY, this::cleanInternal).orElseGet(() -> {
            log.debug("Skipping database token registry cleanup because another node holds the cleanup lock");
            return 0;
        });
    }

    private int cleanInternal() {
        final int batchSize = Math.max(1, properties.getBatchSize());
        int total = tokenRegistry.deleteExpiredByTime(batchSize);

        if (shouldRunFullScan()) {
            total += tokenRegistry.deleteExpiredBySemantics(batchSize);
        }
        if (total > 0) {
            log.debug("[{}] expired tokens removed from the database registry", total);
        }
        return total;
    }

    @Override
    public int cleanToken(final Token token) {
        if (token == null) {
            return 0;
        }
        log.debug("Cleaning up expired token [{}]", token.getId());
        try {
            return tokenRegistry.deleteToken(token);
        } catch (final Exception e) {
            log.error("Failed to clean up expired token [{}]", token.getId(), e);
            return 0;
        }
    }

    /**
     * 首次执行以及之后每 {@code full-scan-interval} 次执行一次全量复核.
     *
     * @return 是否执行全量复核
     */
    private boolean shouldRunFullScan() {
        final int interval = properties.getFullScanInterval();
        return interval > 0 && (runs.incrementAndGet() - 1) % interval == 0;
    }
}
