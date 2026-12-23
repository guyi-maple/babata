package cc.guyimaple.project.babata.device;

import cc.guyimaple.project.babata.device.service.DeviceService;
import cc.guyimaple.project.babata.device.service.RecruitmentService;
import jakarta.websocket.DeploymentException;
import jakarta.websocket.server.ServerContainer;
import jakarta.websocket.server.ServerEndpointConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 单实例设备网关；网络发送与数据库事务分离，连接关闭后由新会话恢复。 */
@Component
@RequiredArgsConstructor
public class DeviceSocket {
    private final DeviceService devices;
    private final com.networknt.schema.Schema protocol = schema();

    private static com.networknt.schema.Schema schema() {
        try (var stream = DeviceSocket.class.getResourceAsStream("/v1.schema.json")) {
            return com.networknt.schema.SchemaRegistry.withDefaultDialect(com.networknt.schema.SpecificationVersion.DRAFT_2020_12)
                    .getSchema(tools.jackson.databind.json.JsonMapper.builder().build().readTree(stream));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
    private final RecruitmentService jobs;
    private final ObjectMapper json;
    private final Map<String, DeviceLink> links = new ConcurrentHashMap<>();
    @Value("${babata.tasks.enabled:true}") private boolean scheduling;

    /** 在内嵌容器就绪后注册设备专用端点。 */
    @EventListener
    void start(ApplicationStartedEvent event) throws DeploymentException {
        if (!(event.getApplicationContext() instanceof WebApplicationContext context)) return;
        var server = (ServerContainer) context.getServletContext().getAttribute(ServerContainer.class.getName());
        if (server == null) return;
        server.addEndpoint(ServerEndpointConfig.Builder.create(DeviceLink.class,"/api/v1/device-ws")
                .configurator(new ServerEndpointConfig.Configurator() {
                    /** 每个连接单独维护游标、限流与会话。 */
                    @Override
                    public <T> T getEndpointInstance(Class<T> type) { return type.cast(new DeviceLink(devices,json,protocol,links)); }
                }).build());
    }

    @Scheduled(fixedDelayString = "${babata.devices.poll-ms:1000}")
    void dispatch() {
        // 优先把取消发给在线终端，后台再清理离线设备的等待。
        links.values().forEach(DeviceLink::poll);
    }

    @Scheduled(fixedDelayString = "${babata.devices.poll-ms:1000}")
    void maintain() {
        if (scheduling) {
            devices.expire();
            jobs.tick();
        }
    }
}
