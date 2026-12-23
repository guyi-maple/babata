package cc.guyimaple.project.agent;

import cc.guyimaple.project.babata.model.ModelConnector;

/** 提供按模型代码解析聊天模型的入口。 */
public interface ChatModelFactory {

    /** 在当前账户范围内查找指定代码对应的模型。 */
    ModelConnector get(String code);

}
