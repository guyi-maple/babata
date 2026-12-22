package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.task.StepWorker;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;

/** 以固定间隔拉取一次任务，避免同一实例重复调度未完成的轮次。 */
@RequiredArgsConstructor
final class TaskPoller {
    private final StepWorker worker;

    @Scheduled(fixedDelayString = "${babata.tasks.poll-ms:1000}")
    void poll() {
        worker.poll();
    }
}
