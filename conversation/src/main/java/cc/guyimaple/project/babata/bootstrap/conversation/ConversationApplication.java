package cc.guyimaple.project.babata.bootstrap.conversation;

import cc.guyimaple.project.babata.conversation.ConversationConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** 独立启动会话服务，只加载本模块与共用功能。 */
@SpringBootApplication
@Import(ConversationConfiguration.class)
public class ConversationApplication {
    /** 读取外部配置并启动会话接口。 */
    public static void main(String[] args) {
        SpringApplication.run(ConversationApplication.class, args);
    }
}
