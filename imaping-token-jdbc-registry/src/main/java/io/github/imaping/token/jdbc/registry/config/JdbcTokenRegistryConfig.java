package io.github.imaping.token.jdbc.registry.config;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.github.imaping.token.api.lock.LockRepository;
import io.github.imaping.token.api.registry.ConcurrentSessionControlTokenRegistry;
import io.github.imaping.token.api.registry.NoOpTokenRegistryCleaner;
import io.github.imaping.token.api.registry.TokenRegistry;
import io.github.imaping.token.api.registry.TokenRegistryCleaner;
import io.github.imaping.token.configuration.IMapingTokenConfigurationProperties;
import io.github.imaping.token.jdbc.registry.JdbcTokenRegistry;
import io.github.imaping.token.jdbc.registry.JdbcTokenRegistryCleaner;
import io.github.imaping.token.jdbc.registry.TokenRegistryMapper;
import io.github.imaping.token.jdbc.registry.dialect.JdbcTokenDialectResolver;
import io.github.imaping.token.jdbc.registry.schema.JdbcTokenSchemaInitializer;
import lombok.extern.slf4j.Slf4j;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.util.ClassUtils;

import javax.sql.DataSource;

/**
 * 数据库 Token 注册表的自动配置.
 *
 * <p>仅在 {@code imaping.token.registry.jdbc.enabled=true} 且存在 {@link DataSource} 时生效,
 * 因此引入依赖本身不会改变既有存储行为.</p>
 *
 * <p>配置类先于 Redis 注册表与 API 默认注册表装配,以保证"显式开启数据库存储"时优先使用数据库实现.</p>
 *
 * <p>多数据库支持:方言由 {@link JdbcTokenDialectResolver} 识别或按配置显式指定,
 * 表是否需要创建由 {@link JdbcTokenSchemaInitializer} 按
 * {@code imaping.token.registry.jdbc.schema-initialization} 决定.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass({MybatisPlusAutoConfiguration.class, DataSource.class, TokenRegistry.class})
@ConditionalOnProperty(prefix = "imaping.token.registry.jdbc", name = "enabled", havingValue = "true")
@ConditionalOnBean(DataSource.class)
@AutoConfigureAfter(MybatisPlusAutoConfiguration.class)
@AutoConfigureBefore(name = {
        "io.github.imaping.token.redis.registry.config.TokenConfig",
        "io.github.imaping.token.api.config.TokenApiConfig",
        "io.github.imaping.token.api.config.TokenSchedulingConfiguration"})
public class JdbcTokenRegistryConfig {

    private static final String REDIS_REGISTRY_CLASS = "io.github.imaping.token.redis.registry.RedisTokenRegistry";

    private static final String REDIS_ENABLED_PROPERTY = "imaping.token.registry.redis.enabled";

    /**
     * 校验存储后端配置互斥性.
     *
     * @param applicationContext 应用上下文
     * @return 空操作
     */
    @Bean
    public Runnable jdbcRegistryConfigurationValidator(final ConfigurableApplicationContext applicationContext) {
        validate(applicationContext.getEnvironment());
        return () -> {
        };
    }

    @Bean
    @ConditionalOnMissingBean
    public JdbcTokenDialectResolver jdbcTokenDialectResolver(final DataSource dataSource,
                                                             final IMapingTokenConfigurationProperties properties) {
        return new JdbcTokenDialectResolver(dataSource, properties.getRegistry().getJdbc());
    }

    /**
     * 建表与结构校验器.
     *
     * <p>仅在表缺失时执行与方言对应的幂等建表脚本;已存在的表只做校验,不会修改结构.</p>
     *
     * @param dataSource     数据源
     * @param dialectResolver 方言解析器
     * @param properties     配置属性
     * @return 建表与结构校验器
     */
    @Bean
    @ConditionalOnMissingBean
    public JdbcTokenSchemaInitializer jdbcTokenSchemaInitializer(final DataSource dataSource,
                                                                 final JdbcTokenDialectResolver dialectResolver,
                                                                 final IMapingTokenConfigurationProperties properties) {
        return new JdbcTokenSchemaInitializer(dataSource, properties.getRegistry().getJdbc(), dialectResolver);
    }

    /**
     * 通过 {@link SqlSessionTemplate} 显式注册并获取 {@link TokenRegistryMapper}.
     *
     * <p>不引入 {@code @MapperScan} / {@code MapperFactoryBean},避免触发 MyBatis-Plus 自动扫描
     * 条件失活而导致宿主应用仅标注 {@code @Mapper} 的业务接口无法被扫描.</p>
     *
     * @param sqlSessionTemplate MyBatis 会话模板
     * @return 注册表 Mapper 代理
     */
    @Bean
    @ConditionalOnMissingBean(TokenRegistryMapper.class)
    public TokenRegistryMapper tokenRegistryMapper(final SqlSessionTemplate sqlSessionTemplate) {
        final org.apache.ibatis.session.Configuration configuration = sqlSessionTemplate.getConfiguration();
        if (!configuration.hasMapper(TokenRegistryMapper.class)) {
            configuration.addMapper(TokenRegistryMapper.class);
        }
        return sqlSessionTemplate.getMapper(TokenRegistryMapper.class);
    }

    @Bean
    @DependsOn("jdbcTokenSchemaInitializer")
    @ConditionalOnMissingBean(name = "jdbcTokenRegistry")
    public JdbcTokenRegistry jdbcTokenRegistry(final TokenRegistryMapper tokenRegistryMapper,
                                               final JdbcTokenDialectResolver dialectResolver,
                                               final IMapingTokenConfigurationProperties properties,
                                               final ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        return new JdbcTokenRegistry(
                tokenRegistryMapper,
                properties.getRegistry().getJdbc(),
                dialectResolver,
                transactionManagerProvider.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(name = TokenRegistry.BEAN_NAME)
    public TokenRegistry tokenRegistry(@Qualifier("jdbcTokenRegistry") final JdbcTokenRegistry jdbcTokenRegistry,
                                       @Qualifier(LockRepository.BEAN_NAME) final LockRepository lockRepository,
                                       final IMapingTokenConfigurationProperties properties) {
        log.info("The relational database is used as the persistence storage for retrieving and managing tokens. "
                + "Concurrent session control relies on the database transaction boundaries and the configured lock repository.");
        return new ConcurrentSessionControlTokenRegistry(
                jdbcTokenRegistry,
                lockRepository,
                properties.getRegistry().getConcurrentSessions());
    }

    @Bean
    @ConditionalOnMissingBean(name = "tokenRegistryCleaner")
    public TokenRegistryCleaner tokenRegistryCleaner(@Qualifier("jdbcTokenRegistry") final JdbcTokenRegistry jdbcTokenRegistry,
                                                     @Qualifier(LockRepository.BEAN_NAME) final LockRepository lockRepository,
                                                     final IMapingTokenConfigurationProperties properties) {
        if (!properties.getRegistry().getCleaner().getSchedule().isEnabled()) {
            log.debug("Token registry cleaner is not enabled; expired tokens are removed lazily on read.");
            return NoOpTokenRegistryCleaner.getInstance();
        }
        return new JdbcTokenRegistryCleaner(jdbcTokenRegistry, properties.getRegistry().getJdbc(), lockRepository);
    }

    private static void validate(final Environment environment) {
        final boolean redisEnabled = environment.getProperty(REDIS_ENABLED_PROPERTY, Boolean.class, Boolean.TRUE);
        final boolean redisPresent = ClassUtils.isPresent(REDIS_REGISTRY_CLASS, JdbcTokenRegistryConfig.class.getClassLoader());
        if (redisEnabled && redisPresent) {
            throw new IllegalStateException("imaping.token.registry.jdbc.enabled 与 " + REDIS_ENABLED_PROPERTY
                    + " 不能同时为 true,请显式关闭其中一个 Token 存储后端");
        }
    }
}
