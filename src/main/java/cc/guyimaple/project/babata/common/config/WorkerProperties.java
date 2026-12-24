package cc.guyimaple.project.babata.common.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 分布式主键生成器的工作节点编号，对应环境变量 BABATA_WORKER_ID。 */
@Component
@ConfigurationProperties("babata.worker")
@Getter
@Setter
public class WorkerProperties {
    private short id = 0;
}
