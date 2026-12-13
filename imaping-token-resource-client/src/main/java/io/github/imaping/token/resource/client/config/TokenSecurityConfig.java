package io.github.imaping.token.resource.client.config;

import io.github.imaping.token.api.factory.TokenFactory;
import io.github.imaping.token.api.jwt.AccessTokenCodec;
import io.github.imaping.token.api.registry.TokenRegistry;
import io.github.imaping.token.configuration.IMapingTokenConfigurationProperties;
import io.github.imaping.token.resource.client.authentication.TokenAuthenticationEntryPoint;
import io.github.imaping.token.resource.client.authentication.TokenAuthenticationProvider;
import io.github.imaping.token.resource.client.filter.TokenAuthenticationFilter;
import lombok.Getter;
import org.apache.commons.lang3.ArrayUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.util.CollectionUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

@Configuration
@EnableWebSecurity
@Getter
@ConditionalOnMissingBean(TokenSecurityConfig.class)
public class TokenSecurityConfig {
    private final TokenRegistry tokenRegistry;

    private final TokenFactory tokenFactory;
    private final AccessTokenCodec accessTokenCodec;

    private final IMapingTokenConfigurationProperties properties;


    public TokenSecurityConfig(TokenRegistry tokenRegistry,
                               @Qualifier(TokenFactory.BEAN_NAME) TokenFactory tokenFactory,
                               @Qualifier(AccessTokenCodec.BEAN_NAME) AccessTokenCodec accessTokenCodec,
                               IMapingTokenConfigurationProperties properties) {
        this.tokenRegistry = tokenRegistry;
        this.tokenFactory = tokenFactory;
        this.accessTokenCodec = accessTokenCodec;
        this.properties = properties;
    }

    @Bean
    public TokenAuthenticationProvider tokenAuthenticationProvider() {
        return new TokenAuthenticationProvider(tokenRegistry,
                accessTokenCodec,
                properties.getAccessToken().getUsageWriteInterval());
    }

    @Bean
    public TokenAuthenticationEntryPoint tokenAuthenticationEntryPoint() {
        return new TokenAuthenticationEntryPoint(properties);
    }

    @Bean
    @Order(2)
    @ConditionalOnMissingBean(name = "imapingApiFilterChain")
    public SecurityFilterChain apiFilterChain(HttpSecurity http) throws Exception {
        http
                .authenticationProvider(tokenAuthenticationProvider())
                .httpBasic(configurer -> configurer.authenticationEntryPoint(tokenAuthenticationEntryPoint()))
                .sessionManagement(configurer -> configurer.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityMatcher(getAllAntMatchers())
                .authorizeHttpRequests(registry -> {
                    authorizeHttpRequests(registry);
                    if (!CollectionUtils.isEmpty(getAuthenticatedAntMatchersWithMethod())) {
                        getAuthenticatedAntMatchersWithMethod().forEach((method, antPatterns) ->
                                registry.requestMatchers(method, antPatterns).authenticated());
                    }
                    if (!ArrayUtils.isEmpty(getAuthenticatedAntMatchers())) {
                        registry.requestMatchers(getAuthenticatedAntMatchers()).authenticated();
                    }
                    if (!ArrayUtils.isEmpty(getPermitAntMatchers())) {
                        registry.requestMatchers(getPermitAntMatchers()).permitAll();
                    }
                    if (!CollectionUtils.isEmpty(getPermitAntMatchersWithMethod())) {
                        getPermitAntMatchersWithMethod().forEach((method, antPatterns) ->
                                registry.requestMatchers(method, antPatterns).permitAll());
                    }
                    if (isAnyRequestAuthenticated()) {
                        registry.anyRequest().authenticated();
                    }
                })
                .logout(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .with(AuthenticationFilterDsl.custom(tokenAuthenticationEntryPoint(), properties), customizer -> {});
        configure(http);
        return http.build();
    }

    protected void authorizeHttpRequests(AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry registry) {
    }

    protected void configure(HttpSecurity http) {
    }

    protected boolean isAnyRequestAuthenticated() {
        return true;
    }

    /**
     * 获取范围
     */
    protected String[] getAllAntMatchers() {
        return new String[]{"/**"};
    }

    /**
     * 不需要授权 AntMatchers
     */
    protected String[] getPermitAntMatchers() {
        return new String[]{"/error"};
    }

    /**
     * 需要授权 AntMatchers
     */
    protected String[] getAuthenticatedAntMatchers() {
        return null;
    }


    /**
     * 不需要授权 AntMatchers with method
     */
    protected Map<HttpMethod, String[]> getPermitAntMatchersWithMethod() {
        Map<HttpMethod, String[]> permitMap = new HashMap<>();
        permitMap.put(HttpMethod.OPTIONS, new String[]{"/**"});
        return permitMap;
    }

    /**
     * 需要授权 AntMatchers with method
     */
    protected Map<HttpMethod, String[]> getAuthenticatedAntMatchersWithMethod() {
        return Collections.emptyMap();
    }

    public static class AuthenticationFilterDsl extends AbstractHttpConfigurer<AuthenticationFilterDsl, HttpSecurity> {

        private final TokenAuthenticationEntryPoint entryPoint;
        private final IMapingTokenConfigurationProperties properties;

        public AuthenticationFilterDsl(TokenAuthenticationEntryPoint entryPoint, IMapingTokenConfigurationProperties properties) {
            this.entryPoint = entryPoint;
            this.properties = properties;
        }

        @Override
        public void configure(HttpSecurity http) {
            AuthenticationManager authenticationManager = http.getSharedObject(AuthenticationManager.class);
            http.addFilterBefore(new TokenAuthenticationFilter(authenticationManager, entryPoint, properties), UsernamePasswordAuthenticationFilter.class);
        }

        public static AuthenticationFilterDsl custom(TokenAuthenticationEntryPoint entryPoint, IMapingTokenConfigurationProperties properties) {
            return new AuthenticationFilterDsl(entryPoint, properties);
        }
    }
}

