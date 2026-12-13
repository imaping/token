package io.github.imaping.token.configuration.model.token;

import com.fasterxml.jackson.annotation.JsonFilter;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

/**
 * 调度配置属性类.
 *
 * <p>配置类仅在内存中使用,无需序列化.</p>
 *
 * @author imaping-team
 * @since 0.0.1
 */
@Getter
@Setter
@Accessors(chain = true)
@JsonFilter("SchedulingProperties")
public class SchedulingProperties {

    /**
     * Whether scheduler should be enabled to schedule the job to run.
     */
    private boolean enabled = true;

    /**
     * 调度任务执行的主机白名单.
     *
     * <p>只有当应用所在主机名匹配该值时,才会在本节点上启用该调度任务;可填精确主机名
     * 或正则表达式.适用于集群/容器化部署下只让指定节点执行清理任务的场景.</p>
     */
    private String enabledOnHost = ".*";

    /**
     * String representation of a start delay of loading data for a data store implementation.
     * This is the delay between scheduler startup and first job’s execution
     */
    private String startDelay = "PT15S";

    /**
     * String representation of a repeat interval of re-loading data for an data store implementation.
     * This is the timeout between consecutive job’s executions.
     */
    private String repeatInterval = "PT2M";
}

