package cc.guyimaple.project.babata.model.service;

import cc.guyimaple.project.babata.model.ModelProfile;
import cc.guyimaple.project.babata.model.ProfileInput;
import cc.guyimaple.project.babata.model.Provider;
import cc.guyimaple.project.babata.model.ProviderInput;
import org.springframework.ai.chat.model.ChatModel;

import java.util.List;

/** 约定账户模型配置管理和聊天模型解析操作。 */
public interface ModelService {

    /** 验证地址和密钥后登记提供方。 */
    Provider create(ProviderInput input);

    /** 在当前账户内修改提供方，地址不变时允许保留密钥。 */
    Provider update(Long id, ProviderInput input);

    /** 在当前账户内更新模型参数并校验提供方。 */
    ModelProfile update(Long id, ProfileInput input);

    /** 分页查询当前账户的公开提供方信息。 */
    List<Provider> providers(int limit, int offset);

    /** 校验推理参数并关联启用的提供方。 */
    ModelProfile create(ProfileInput input);

    /** 分页返回当前账户的模型配置。 */
    List<ModelProfile> profiles(int limit, int offset);

    /** 按配置标识构建可调用的聊天模型。 */
    ChatModel byId(Long id);

    /** 构建由持久调度器管理重试和生成上限的模型。 */
    ChatModel forTask(Long id);

    /** 验证模型及所属提供方是否同时启用。 */
    boolean available(Long id);

    /** 按账户内的配置名称解析模型。 */
    ChatModel byName(String name);

    /** 发起最小模型请求并判断是否获得有效响应。 */
    boolean test(Long id);
}
