package cc.guyimaple.project.babata.common.config;

import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 将 Spring 绑定的工作节点配置交给 Hibernate 管理的主键生成器。 */
@Configuration(proxyBeanMethods = false)
class IdConfiguration {
    @Bean
    HibernatePropertiesCustomizer workerSettings(WorkerProperties worker) {
        return settings -> settings.put(WorkerProperties.class.getName(), worker);
    }
}
