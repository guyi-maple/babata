package cc.guyimaple.project.babata.agent.service;

import cc.guyimaple.project.babata.agent.domain.AgentRuntime;
import cc.guyimaple.project.babata.common.domain.RunEvent;
import cc.guyimaple.project.babata.agent.web.request.AgentTestInput;
import cc.guyimaple.project.babata.agent.web.response.AgentTestResult;
import reactor.core.publisher.Flux;

import java.util.UUID;

/** 提供账户隔离的调试和运行取消操作。 */
public interface RunService extends AgentRuntime {
    /** 启动指定版本的调试并转发事件。 */
    Flux<RunEvent> stream(Long agentId, AgentTestInput input);

    /** 等待调试结束并返回输出和用量。 */
    AgentTestResult debug(Long agentId, AgentTestInput input);

    /** 按当前账户和运行标识停止活跃任务。 */
    void cancel(UUID runId);
}
