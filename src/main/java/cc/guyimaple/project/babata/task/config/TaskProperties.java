package cc.guyimaple.project.babata.task.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 任务调度开关、失租接管次数限制及租约和轮询时间。 */
@Component
@ConfigurationProperties("babata.tasks")
@Getter
@Setter
public class TaskProperties {
    private boolean enabled = true;
    private int maxAttempts = 3;
    private int leaseSeconds = 60;
    private long pollMs = 1000;

    /** 绑定配置时限制失租恢复时的单步尝试次数，首次执行也计入上限。 */
    public void setMaxAttempts(int maxAttempts) {
        if (maxAttempts < 1 || maxAttempts > 20) throw new IllegalArgumentException("Invalid max attempts");
        this.maxAttempts = maxAttempts;
    }
}
