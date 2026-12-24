package cc.guyimaple.project.babata;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 从业务根包启动 Babata，自动扫描各模块的组件、实体和仓库。 */
@SpringBootApplication
public class Application {

    /** 传递启动参数并初始化 Spring 应用上下文。 */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
