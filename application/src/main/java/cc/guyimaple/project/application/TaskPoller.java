package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.task.StepWorker;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;

/** 以固定间隔拉取一次任务，避免同一实例重复调度未完成的轮次。 */
@RequiredArgsConstructor
final class TaskPoller {
    private final cc.guyimaple.project.babata.domain.task.service.RenderService renders;
    private final cc.guyimaple.project.babata.domain.task.service.FlowGramService flowGram;
    private final StepWorker worker;
    private final cc.guyimaple.project.babata.orchestration.service.GraphService graphs;

    private final cc.guyimaple.project.babata.task.service.TaskMaintenance timers;
    private final cc.guyimaple.project.babata.task.service.WaitService waits;
    private final java.time.Clock clock;

    @Scheduled(fixedDelayString = "${babata.tasks.poll-ms:1000}")
    void maintain() {
        renders.poll();
        timers.fire(clock.instant());
        waits.deliver();
        // 每条订阅独立提交，限制每轮耗时。
        for (int i = 0; i < 32; i++) {
            boolean resumed = waits.resume();
            if (!graphs.advance() && !resumed) break;
        }
    }

    @Scheduled(fixedDelayString = "${babata.tasks.poll-ms:1000}")
    void pollFlowGram() {
        flowGram.poll();
    }

    @Scheduled(fixedDelayString = "${babata.tasks.poll-ms:1000}")
    void poll() {
        worker.poll();
    }
}
