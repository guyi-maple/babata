package cc.guyimaple.project.babata.task.runtime;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.task.domain.StepExecutor;
import cc.guyimaple.project.babata.task.domain.StepOutcome;
import cc.guyimaple.project.babata.task.service.StepLeaseService;
import java.util.UUID;
import java.util.concurrent.*;

/** 每轮领取一个步骤，使用独立虚拟线程执行并在等待期间定时续租。 */
public final class StepWorker {
    private final StepLeaseService leases;
    private final StepExecutor executor;
    private final int seconds;
    private final String worker = UUID.randomUUID().toString();

    /** 校验租期，确保按三分之一周期续租时至少有一次调度机会。 */
    public StepWorker(StepLeaseService leases, StepExecutor executor, int seconds) {
        if (seconds < 1) throw new IllegalArgumentException("Invalid lease duration");
        this.leases = leases;
        this.executor = executor;
        this.seconds = seconds;
    }

    /** 领取事务提交后再启动执行，只有持租者成功提交终态时返回 true。 */
    public boolean poll() {
        var claim = leases.claim(worker, seconds);
        if (claim.isEmpty()) return false;
        var attempt = claim.get();
        var future = new FutureTask<>(() -> executor.execute(attempt));
        Thread.startVirtualThread(future);
        StepOutcome result;
        try {
            long renewAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds) / 3;
            while (true) {
                try {
                    result = future.get(Math.min(250, seconds * 1000L / 3), TimeUnit.MILLISECONDS);
                    break;
                } catch (TimeoutException due) {
                    // 取消检测独立于长租期，失去执行权时中断等待并传播到 AgentRuntime。
                    if (System.nanoTime() < renewAt) {
                        if (leases.active(attempt)) continue;
                    } else if (leases.renew(attempt, seconds)) {
                        renewAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds) / 3;
                        continue;
                    }
                    // 失租或取消后不再等待外部调用，提交仍须经过数据库令牌检查。
                    result = new StepOutcome(ExecutionState.FAILED, null, null, "LEASE_LOST");
                    break;
                }
            }
        } catch (ExecutionException failure) {
            // 异常正文可能含上游请求或凭据，只保存稳定的错误码。
            result = new StepOutcome(ExecutionState.FAILED, null, null, "EXECUTION_FAILED");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            future.cancel(true);
        }
        return leases.finish(attempt, result);
    }
}
