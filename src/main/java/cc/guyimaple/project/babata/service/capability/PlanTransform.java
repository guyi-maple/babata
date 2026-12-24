package cc.guyimaple.project.babata.service.capability;

import java.util.Map;

/** 受授权的本地纯转换，必须由提供方显式注册。 */
public interface PlanTransform {
    /** 返回操作的版本化引用。 */
    String ref();

    /** 将所属账户的输入引用转换为图节点输出。 */
    Map<String,Object> apply(long owner,String input);
}
