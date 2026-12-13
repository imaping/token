package io.github.imaping.token.jdbc.registry;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.imaping.token.api.model.Token;

/**
 * Token 载荷的 JSON 编解码器.
 *
 * <p>与 Redis 实现保持一致的序列化策略:开启默认类型信息,以便还原
 * {@link io.github.imaping.token.api.expiration.ExpirationPolicy} 等接口字段的具体类型.</p>
 *
 * <p>注意:{@link Token} 上声明的 {@code @JsonTypeInfo(use = Id.CLASS)} 会把实现类全限定名
 * 写入载荷,重命名实现类包名会导致历史数据无法反序列化,升级时需迁移数据.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
public final class TokenPayloadCodec {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    static {
        OBJECT_MAPPER.setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY);
        OBJECT_MAPPER.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        OBJECT_MAPPER.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        OBJECT_MAPPER.registerModule(new JavaTimeModule());
        OBJECT_MAPPER.activateDefaultTyping(
                OBJECT_MAPPER.getPolymorphicTypeValidator(),
                ObjectMapper.DefaultTyping.NON_FINAL,
                JsonTypeInfo.As.PROPERTY);
    }

    private TokenPayloadCodec() {
    }

    /**
     * 将 Token 序列化为 JSON 字符串.
     *
     * @param token 待序列化的 Token,允许为 {@code null}
     * @return JSON 字符串,入参为 {@code null} 时返回 {@code null}
     */
    public static String toJson(final Token token) {
        if (token == null) {
            return null;
        }
        try {
            return OBJECT_MAPPER.writeValueAsString(token);
        } catch (final Exception e) {
            throw new IllegalArgumentException("Failed to serialize token [" + token.getId() + "]", e);
        }
    }

    /**
     * 将 JSON 字符串反序列化为 Token.
     *
     * @param json JSON 字符串,允许为 {@code null} 或空白
     * @return Token 实例,入参为空时返回 {@code null}
     */
    public static Token fromJson(final String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readValue(json, Token.class);
        } catch (final Exception e) {
            throw new IllegalArgumentException("Failed to deserialize token payload", e);
        }
    }
}
