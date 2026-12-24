package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.common.config.WorkerProperties;
import cc.guyimaple.project.babata.device.config.DeviceProperties;
import cc.guyimaple.project.babata.model.config.ModelProperties;
import cc.guyimaple.project.babata.task.config.TaskProperties;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.junit.jupiter.api.Assertions.*;

/** 用独立上下文核对配置默认值和外部属性绑定，避免依赖本机部署参数。 */
@EnableConfigurationProperties
class ConfigurationBindingTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ConfigurationBindingTest.class, TaskProperties.class, DeviceProperties.class,
                    ModelProperties.class, WorkerProperties.class)
            .withInitializer(context -> context.getEnvironment().getPropertySources().remove("systemEnvironment"));

    @Test
    void preservesDefaults() {
        runner.run(context -> {
            var tasks = context.getBean(TaskProperties.class);
            assertTrue(tasks.isEnabled());
            assertEquals(3, tasks.getMaxAttempts());
            assertEquals(60, tasks.getLeaseSeconds());
            assertEquals(1000, tasks.getPollMs());
            var devices = context.getBean(DeviceProperties.class);
            assertEquals(15, devices.getHeartbeat());
            assertEquals(45, devices.getOffline());
            assertEquals(1000, devices.getPollMs());
            assertEquals(0, context.getBean(WorkerProperties.class).getId());
        });
    }

    @Test
    void validatesAttemptLimit() {
        runner.withPropertyValues("babata.tasks.max-attempts=20")
                .run(context -> assertEquals(20, context.getBean(TaskProperties.class).getMaxAttempts()));
        for (int invalid : new int[]{0, 21}) {
            runner.withPropertyValues("babata.tasks.max-attempts=" + invalid)
                    .run(context -> assertNotNull(context.getStartupFailure()));
        }
    }

    @Test
    void bindsWorkerEnvironmentVariable() {
        runner.withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("worker-env", Map.of("BABATA_WORKER_ID", "12"))))
                .run(context -> assertEquals(12, context.getBean(WorkerProperties.class).getId()));
    }

    @Test
    void bindsOverridesByModule() {
        runner.withPropertyValues("babata.tasks.enabled=false", "babata.tasks.poll-ms=125",
                "babata.devices.poll-ms=250", "babata.worker.id=7",
                "babata.models.allowed-base-urls=https://one.example,https://two.example")
                .run(context -> {
                    assertFalse(context.getBean(TaskProperties.class).isEnabled());
                    assertEquals(125, context.getBean(TaskProperties.class).getPollMs());
                    assertEquals(250, context.getBean(DeviceProperties.class).getPollMs());
                    assertEquals(7, context.getBean(WorkerProperties.class).getId());
                    assertEquals(Set.of("https://one.example", "https://two.example"),
                            context.getBean(ModelProperties.class).getAllowedBaseUrls());
                });
    }
}
