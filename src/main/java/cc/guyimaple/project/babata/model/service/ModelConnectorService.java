package cc.guyimaple.project.babata.model.service;

import cc.guyimaple.project.babata.model.connector.ModelConnector;
import cc.guyimaple.project.babata.model.web.request.ModelConnectorInput;
import cc.guyimaple.project.babata.model.web.response.ModelConnectorView;
import java.util.List;

/** 管理账户内模型连接器并按不可变修订解析运行实例。 */
public interface ModelConnectorService {
    /** 校验端点与参数，创建连接器及首个修订。 */
    ModelConnectorView create(ModelConnectorInput input);

    /** 追加配置修订并原子切换实例指针。 */
    ModelConnectorView update(Long id, ModelConnectorInput input);

    /** 分页加载实例及其当前修订，隐藏密钥。 */
    List<ModelConnectorView> list(int limit, int offset);

    /** 校验账户归属与可用性，未指定连接器时按账户偏好选择当前修订。 */
    Long currentRevision(Long id);

    /** 按已发布修订构造普通推理连接器。 */
    ModelConnector byRevision(Long revisionId);

    /** 构造由持久任务管理重试的连接器。 */
    ModelConnector forTask(Long revisionId);

    /** 发送最小请求并判断是否获得有效回复。 */
    boolean test(Long id);
}
