package cc.guyimaple.project.babata.bootstrap.task;

import cc.guyimaple.project.babata.task.TaskConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** 独立启动任务服务，只加载本模块与共用功能。 */
@SpringBootApplication
@Import(TaskConfiguration.class)
public class TaskApplication {
    /** 读取外部配置并启动任务接口。 */
    public static void main(String[] args) {
        SpringApplication.run(TaskApplication.class, args);
    }
}
