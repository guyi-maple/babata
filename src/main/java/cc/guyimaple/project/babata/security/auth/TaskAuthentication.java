package cc.guyimaple.project.babata.security.auth;

import cc.guyimaple.project.babata.common.domain.StepAttempt;
import org.springframework.security.authentication.AbstractAuthenticationToken;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.concurrent.atomic.AtomicInteger;

/** 仅供调度线程和它的工具回调使用的短期身份，不携带用户令牌或 HTTP 权限。 */
public final class TaskAuthentication extends AbstractAuthenticationToken {
    private final StepAttempt attempt;
    private final transient BooleanSupplier active;
    private final AtomicInteger toolSequence = new AtomicInteger();
    private volatile String failure;

    /** 取得经过租约校验的尝试，用于绑定框架检查点和预算。 */
    public StepAttempt attempt() {
        return attempt;
    }

    /** 将模型调用的脱敏错误分类传回消费事件的工作线程。 */
    public void failed(String reason) {
        failure = reason;
    }

    /** 获取本次执行最近的模型错误分类。 */
    public String failure() {
        return failure;
    }

    /** 为新工具调用分配步骤内的幂等序号。 */
    public int nextToolCall() {
        return toolSequence.incrementAndGet();
    }

    /** 读取当前已分配的工具调用序号，用于持久化已完成轮次。 */
    public int toolSequence() {
        return toolSequence.get();
    }

    /** 仅在新尝试尚未调用工具时恢复已确认轮次的序号。 */
    public void restoreToolSequence(int sequence) {
        if (sequence < 0 || !toolSequence.compareAndSet(0, sequence)) {
            throw new IllegalStateException("Invalid tool checkpoint");
        }
    }

    /** 由已提交的尝试建立身份，首次使用前验证数据库中的实际执行权。 */
    public TaskAuthentication(StepAttempt attempt, BooleanSupplier active) {
        super(List.of());
        this.attempt = Objects.requireNonNull(attempt);
        this.active = Objects.requireNonNull(active);
        if (!active.getAsBoolean()) throw new IllegalStateException("Inactive task");
        super.setAuthenticated(true);
    }

    /** 在异步工具回调前重新检查租约与取消状态。 */
    public boolean active() {
        return isAuthenticated() && active != null && active.getAsBoolean();
    }

    /** 提供与尝试次数无关的业务幂等键前缀。 */
    public String invocationPrefix() {
        return attempt.idempotencyKey();
    }

    /** 后台执行没有可转发的登录凭据。 */
    @Override
    public Object getCredentials() {
        return null;
    }

    /** 仅返回已领取步骤所属的账户标识。 */
    @Override
    public Long getPrincipal() {
        return attempt.ownerId();
    }
}
