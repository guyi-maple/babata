package cc.guyimaple.project.babata.task;

import cc.guyimaple.project.agent.config.AgentConfiguration;
import cc.guyimaple.project.babata.task.service.impl.ManualTaskServiceImpl;
import cc.guyimaple.project.babata.task.service.impl.TaskRunServiceImpl;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** 注册任务业务的服务和持久层，独立启动与组合部署共用同一配置。 */
@Configuration(proxyBeanMethods = false)
@Import({AgentConfiguration.class, ManualTaskServiceImpl.class, TaskRunServiceImpl.class})
@ComponentScan({"cc.guyimaple.project.babata.task",
        "cc.guyimaple.project.babata.device",
        "cc.guyimaple.project.babata.orchestration"})
@EntityScan({"cc.guyimaple.project.babata.task.domain.entity",
        "cc.guyimaple.project.babata.device.domain.entity",
        "cc.guyimaple.project.babata.orchestration.domain.entity"})
@EnableJpaRepositories({"cc.guyimaple.project.babata.task.domain.repository",
        "cc.guyimaple.project.babata.device.domain.repository",
        "cc.guyimaple.project.babata.orchestration.domain.repository"})
public class TaskConfiguration {
}
