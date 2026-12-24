package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.common.domain.AgentInput;
import cc.guyimaple.project.babata.common.domain.RunContext;
import cc.guyimaple.project.babata.common.domain.RunEvent;
import cc.guyimaple.project.babata.common.domain.RunHandle;
import cc.guyimaple.project.babata.common.domain.RunIdentificationRef;
import lombok.RequiredArgsConstructor;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Sinks;
import java.util.Map;
import java.util.concurrent.Flow;

/** 单订阅运行，使用命令序号去重，取消只有收到设备确认后才结束。 */
@RequiredArgsConstructor
final class AcpPending implements RunHandle {
    final Map<Long, AcpPending> active;
    final DeviceBinding binding;
    final RunContext context;
    final AgentInput input;
    final StringBuilder output = new StringBuilder();
    final Sinks.Many<RunEvent> events = Sinks.many().unicast().onBackpressureBuffer();
    boolean sent, done, cancelled, cancelSent;
    long sequence;
    long emitted;
    reactor.core.Disposable expiry;

    String id() { return context.runId().toString(); }

    /** 返回平台运行标识，避免暴露设备本地会话。 */
    public RunIdentificationRef identification() {
        return new RunIdentificationRef(context.ownerId(), context.runId());
    }

    /** 订阅取消时通知原设备停止。 */
    public Flow.Publisher<RunEvent> events() {
        return JdkFlowAdapter.publisherToFlowPublisher(events.asFlux().doOnCancel(this::cancel));
    }

    synchronized void cancel() {
        cancelled = true;
        if (!sent) finish("run.cancelled", "");
    }

    void finish(String type, String text) {
        if (done) return;
        done = true;
        active.remove(binding.device(), this);
        if (expiry != null) expiry.dispose();
        events.tryEmitNext(new RunEvent(context.runId(), ++emitted, type, text, null));
        events.tryEmitComplete();
    }
}
