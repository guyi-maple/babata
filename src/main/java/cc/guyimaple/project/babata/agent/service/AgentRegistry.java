package cc.guyimaple.project.babata.agent.service;

import cc.guyimaple.project.babata.agent.domain.AgentHandle;
import cc.guyimaple.project.babata.common.domain.AgentVersionRef;
import cc.guyimaple.project.babata.agent.web.response.AgentDefinition;
import cc.guyimaple.project.babata.agent.web.request.AgentDraft;
import cc.guyimaple.project.babata.agent.domain.dto.AgentSelection;
import cc.guyimaple.project.babata.agent.web.request.NewAgent;
import cc.guyimaple.project.babata.agent.web.response.PublishedAgent;
import java.util.List;

/** 约定账户内智能体编辑、发布和运行解析操作。 */
public interface AgentRegistry {

    /** 核对账户和版本归属，省略版本时返回当前已发布的版本。 */
    AgentSelection select(Long id, Long versionId);

    /** 分页列出定义及草稿状态。 */
    List<AgentDefinition> list(int limit, int offset);

    /** 查询当前账户下的智能体详情。 */
    AgentDefinition get(Long id);

    /** 校验种类与基本信息后建立定义。 */
    AgentDefinition create(NewAgent input);

    /** 读取指定智能体尚未发布的配置。 */
    AgentDraft draft(Long id);

    /** 按预期修订号写入草稿并推进修订号。 */
    AgentDefinition save(Long id, long expected, AgentDraft draft);

    /** 将匹配修订号的草稿发布为当前版本。 */
    PublishedAgent publish(Long id, long expected);

    /** 校验修订号后切换到指定历史版本。 */
    AgentDefinition activate(Long id, Long version, long expected);

    /** 按版本号从新到旧分页列出快照。 */
    List<PublishedAgent> versions(Long id, int limit, int offset);

    /** 在指定智能体内查询目标版本。 */
    PublishedAgent version(Long id, Long version);

    /** 验证版本归属与模型可用性后取得运行句柄。 */
    AgentHandle resolve(AgentVersionRef ref);
}
