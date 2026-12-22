package cc.guyimaple.project.agent.registry.service;

import cc.guyimaple.project.agent.registry.AgentDefinition;
import cc.guyimaple.project.agent.registry.AgentDraft;
import cc.guyimaple.project.agent.registry.NewAgent;
import cc.guyimaple.project.agent.registry.PublishedAgent;
import cc.guyimaple.project.babata.domain.AgentHandle;
import cc.guyimaple.project.babata.domain.AgentVersionRef;

import java.util.List;
import java.util.UUID;

/** 约定账户内智能体编辑、发布和运行解析操作。 */
public interface AgentRegistry {

    /** 分页列出定义及草稿状态。 */
    List<AgentDefinition> list(int limit, int offset);

    /** 查询当前账户下的智能体详情。 */
    AgentDefinition get(UUID id);

    /** 校验种类与基本信息后建立定义。 */
    AgentDefinition create(NewAgent input);

    /** 读取指定智能体尚未发布的配置。 */
    AgentDraft draft(UUID id);

    /** 按预期修订号写入草稿并推进修订号。 */
    AgentDefinition save(UUID id, long expected, AgentDraft draft);

    /** 将匹配修订号的草稿发布为当前版本。 */
    PublishedAgent publish(UUID id, long expected);

    /** 校验修订号后切换到指定历史版本。 */
    AgentDefinition activate(UUID id, UUID version, long expected);

    /** 按版本号从新到旧分页列出快照。 */
    List<PublishedAgent> versions(UUID id, int limit, int offset);

    /** 在指定智能体内查询目标版本。 */
    PublishedAgent version(UUID id, UUID version);

    /** 验证版本归属与资源权限后取得运行句柄。 */
    AgentHandle resolve(AgentVersionRef ref);
}
