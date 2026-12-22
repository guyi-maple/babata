package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.domain.task.StepExecutor;
import cc.guyimaple.project.babata.task.StepWorker;
import cc.guyimaple.project.babata.task.SchedulerLimits;
import cc.guyimaple.project.babata.task.service.impl.ExecutionJournalImpl;
import cc.guyimaple.project.babata.task.service.StepLeaseService;
import cc.guyimaple.project.babata.task.service.impl.StepLeaseServiceImpl;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 装配每个应用实例独立的持久任务轮询器和事务服务。 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Import({StepLeaseServiceImpl.class, ExecutionJournalImpl.class})
class TaskScheduling {
    @Bean
    SchedulerLimits limits(@Value("${babata.tasks.global-limit:5}") int global,
                           @Value("${babata.tasks.owner-limit:3}") int owner,
                           @Value("${babata.tasks.model-limit:2}") int model,
                           @Value("${babata.tasks.max-attempts:3}") int maxAttempts) {
        return new SchedulerLimits(global, owner, model, maxAttempts);
    }

    @Bean
    StepWorker stepWorker(StepLeaseService leases, StepExecutor executor,
                          @Value("${babata.tasks.lease-seconds:60}") int seconds) {
        return new StepWorker(leases, executor, seconds);
    }

    @Bean
    @ConditionalOnProperty(name = "babata.tasks.enabled", matchIfMissing = true)
    TaskPoller taskPoller(StepWorker worker) {
        return new TaskPoller(worker);
    }
}
