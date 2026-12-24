package cc.guyimaple.project.babata.tasksdk.service.impl;

import cc.guyimaple.project.babata.tasksdk.*;
import cc.guyimaple.project.babata.tasksdk.service.TaskClient;
import lombok.RequiredArgsConstructor;
import org.springframework.web.client.RestClient;
import java.util.List;

/** 通过配置的任务服务地址转发当前用户的委派操作。 */
@RequiredArgsConstructor
public class RemoteTaskClient implements TaskClient {
    private final RestClient http;

    /** 拉取当前用户可见的少量候选。 */
    public List<Choice> choices() {
        return List.of(http.get().uri("/choices").retrieve().body(Choice[].class));
    }

    /** 将会话服务确认的来源交给任务服务。 */
    public TaskCard preview(Delegation command) {
        return http.post().uri("/preview").body(command).retrieve().body(TaskCard.class);
    }

    /** 使用原始修订和摘要提交用户的决定。 */
    public TaskCard decide(long id, Decision decision) {
        return http.post().uri("/{id}/decision", id).body(decision).retrieve().body(TaskCard.class);
    }

    /** 查询任务卡和运行号。 */
    public TaskCard card(long id) {
        return http.get().uri("/{id}", id).retrieve().body(TaskCard.class);
    }

    /** 获取近期任务概览。 */
    public String recent() {
        return http.get().uri("/recent").retrieve().body(String.class);
    }
    /** 转发带来源的查询和控制意图，沿用用户身份与服务凭据。 */
    public ManagementReply manage(Management command) {
        return http.post().uri("/manage").body(command).retrieve().body(ManagementReply.class);
    }

    /** 通过受信任务服务以请求正文检索，避免把用户目标嵌入 URL。 */
    public tools.jackson.databind.JsonNode discover(DiscoveryRequest request) {
        return http.post().uri("/discover").body(request).retrieve().body(tools.jackson.databind.JsonNode.class);
    }


    /** 将配置建议和消息来源交给远端任务服务复核。 */
    public String configure(ConfigurationTurn turn) {
        return http.post().uri("/configure").body(turn).retrieve().body(String.class);
    }

    /** 通过带服务凭据和用户令牌的连接传递资源工具请求。 */
    public tools.jackson.databind.JsonNode resourceTool(tools.jackson.databind.JsonNode request) {
        return http.post().uri("/resource-tool").body(request).retrieve().body(tools.jackson.databind.JsonNode.class);
    }
}
