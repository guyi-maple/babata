package cc.guyimaple.project.application;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** 统一启动 Babata，扫描业务组件、实体和仓库。 */
@SpringBootApplication(scanBasePackages = "cc.guyimaple.project.babata")
@EntityScan("cc.guyimaple.project.babata.entity")
@EnableJpaRepositories("cc.guyimaple.project.babata.repository")
public class Application {

    /** 传递启动参数并初始化 Spring 应用上下文。 */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
