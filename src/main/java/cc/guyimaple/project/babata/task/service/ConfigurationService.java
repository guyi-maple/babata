package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.delegation.domain.dto.ConfigurationCommand;
import cc.guyimaple.project.babata.delegation.domain.dto.ConfigurationTurn;
import java.util.List;
import java.util.Map;

/** 管理受限的声明式配置，区分用户决定和助手建议。 */
public interface ConfigurationService {
    /** 按用户身份、预期版本和幂等键处理配置操作。 */
    Map<String,Object> command(String key, ConfigurationCommand request);

    /** 按可信消息号限制助手只能草拟、查询和使用已指定的单次许可。 */
    String suggest(ConfigurationTurn turn);

    /** 返回本人各配置的最新版本和可复用引用。 */
    List<Map<String,Object>> list();

    /** 分页核对本人配置的操作来源和修订快照。 */
    List<Map<String,Object>> history(String kind, String name, int limit, int offset);
}
