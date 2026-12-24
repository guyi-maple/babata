package cc.guyimaple.project.babata.device.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 设备心跳和离线阈值以秒计，消息轮询间隔以毫秒计。 */
@Component
@ConfigurationProperties("babata.devices")
@Getter
@Setter
public class DeviceProperties {
    private int heartbeat = 15;
    private int offline = 45;
    private long pollMs = 1000;
}
