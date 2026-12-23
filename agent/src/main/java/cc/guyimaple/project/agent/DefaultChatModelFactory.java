package cc.guyimaple.project.agent;

import cc.guyimaple.project.babata.model.ModelConnector;

import java.util.function.Function;

/** 按请求解析当前账户的模型，避免不同账户按同名配置共享客户端。 */
public record DefaultChatModelFactory(Function<String, ModelConnector> resolve) implements ChatModelFactory {
    /** 将配置代码交给账户相关的解析函数。 */
    @Override
    public ModelConnector get(String code) {
        return resolve.apply(code);
    }
}
