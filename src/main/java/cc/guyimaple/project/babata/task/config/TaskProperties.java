package cc.guyimaple.project.babata.task.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 任务调度开关、并发限额、重试次数及租约和轮询时间。 */
@Component
@ConfigurationProperties("babata.tasks")
@Getter
@Setter
public class TaskProperties {
    private boolean enabled = true;
    private int globalLimit = 5;
    private int ownerLimit = 3;
    private int modelLimit = 2;
    private int maxAttempts = 3;
    private int leaseSeconds = 60;
    private long pollMs = 1000;
}
