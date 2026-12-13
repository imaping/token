package io.github.imaping.token.configuration.model.cas;

import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * 对接传统 CAS 服务端的配置属性类.
 *
 * <p>当需要向外部 CAS 服务端校验票据时使用,提供服务端前缀与校验地址;
 * 未显式提供校验地址时,默认使用 CAS 3 协议的 {@code /p3/serviceValidate} .</p>
 *
 * <p>配置类仅在内存中使用,无需序列化.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Getter
@Setter
@Accessors(chain = true)
public class CasProperties {

    /**
     * CAS 服务端基础地址,例如 {@code https://cas.example.com/cas}.
     */
    private String prefix;

    /**
     * 票据校验地址.为空时由 {@link #prefix} 拼出默认地址.
     */
    private String validateUrl;

    public String getValidateUrl() {
        Assert.notNull(prefix, "CAS 服务端前缀 (imaping.cas.prefix) 不能为空");
        if (!StringUtils.hasText(validateUrl)) {
            return prefix + "/p3/serviceValidate";
        }
        return prefix;
    }
}

