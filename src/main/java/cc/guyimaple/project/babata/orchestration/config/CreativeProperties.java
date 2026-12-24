package cc.guyimaple.project.babata.orchestration.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 文件作业队列目录和受信任的模板清单路径。 */
@Component
@ConfigurationProperties("babata.creative")
@Getter
@Setter
public class CreativeProperties {
    private String directory = "";
    private String contracts;
}
