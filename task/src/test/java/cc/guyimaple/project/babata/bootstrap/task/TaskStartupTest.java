package cc.guyimaple.project.babata.bootstrap.task;

import cc.guyimaple.project.babata.task.controller.TaskController;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/** 在本模块的独立类路径上验证迁移、仓库和 HTTP 服务装配。 */
class TaskStartupTest {
    @Test
    void startsIndependently() {
        // 使用隔离的数据库和随机端口，避免依赖组合应用或开发环境数据。
        try (var db = new PostgreSQLContainer("postgres:17")) {
            db.start();
            try (var app = new SpringApplicationBuilder(TaskApplication.class).run(
                    "--server.port=0", "--babata.tasks.enabled=false",
                    "--spring.datasource.url=" + db.getJdbcUrl(),
                    "--spring.datasource.username=" + db.getUsername(),
                    "--spring.datasource.password=" + db.getPassword(),
                    "--spring.jpa.hibernate.ddl-auto=validate",
                    "--babata.oidc.issuer=http://localhost/issuer",
                    "--babata.oidc.jwks=http://localhost/jwks",
                    "--babata.oidc.audience=test",
                    "--babata.models.allowed-base-urls=http://localhost")) {
                assertNotNull(app.getBean(TaskController.class));
                assertNotNull(app.getBean(TaskRepository.class));
            }
        }
    }
}
