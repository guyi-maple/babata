package cc.guyimaple.project.babata.orchestration.planner;

import java.util.Map;

/** 由独立扩展声明旧版单字段节点的映射，核心不预置任何操作。 */
public interface PlanAdapter {
    /** 返回引用到受信参数、授权范围、输入输出媒体类型的映射。 */
    Map<String,Map<String,String>> contracts();
}
