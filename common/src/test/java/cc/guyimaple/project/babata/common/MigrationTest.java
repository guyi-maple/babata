package cc.guyimaple.project.babata.common;

import cc.guyimaple.project.babata.common.domain.entity.AgentEntity;
import cc.guyimaple.project.babata.common.domain.entity.LegacyAgentEntity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceConfiguration;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证旧智能体记录跨版本保留及重复执行迁移的安全性。 */
class MigrationTest {
    @Test
    void upgradesExistingAgentsAndReappliesSafely() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            try (var connection = postgres.createConnection("");
                 var resources = new ClassLoaderResourceAccessor();
                 var db = new Liquibase("db/changelog/db.changelog-master.yaml", resources,
                         new JdbcConnection(connection))) {
                var contexts = new Contexts();
                var labels = new LabelExpression();
                db.update(2, contexts, labels);
                // 旧表尚无 type 列，写入时使用旧版本映射。
                try (var legacy = factory(postgres, LegacyAgentEntity.class)) {
                    var row = new LegacyAgentEntity("legacy");
                    row.setId(1L);
                    legacy.runInTransaction(em -> em.persist(row));
                }
                db.update(contexts, labels);
                db.update(contexts, labels);
                // 重建持久化上下文，以当前映射验证新增列及旧数据。
                try (var current = factory(postgres, AgentEntity.class)) {
                    var agent = current.callInTransaction(em -> em.find(AgentEntity.class, 1L));
                    assertEquals("legacy", agent.getCode());
                    assertNull(agent.getType());
                    assertNotNull(agent.getCreateAt());
                    assertNotNull(agent.getUpdateAt());
                    // 验证基类的主键生成器和审计字段在实际写入后可读。
                    var created = new AgentEntity();
                    created.setCode("fresh");
                    current.runInTransaction(em -> em.persist(created));
                    assertNotNull(created.getId());
                    var saved = current.callInTransaction(em -> em.find(AgentEntity.class, created.getId()));
                    assertNotNull(saved.getCreateAt());
                    assertNotNull(saved.getUpdateAt());
                    // 插入时间来自容器数据库，更新来自 JVM。比较两次 JVM 更新，避免跨时钟偏差。
                    current.runInTransaction(em -> em.find(AgentEntity.class, created.getId()).setCode("first-edit"));
                    var firstEdit = current.callInTransaction(em -> em.find(AgentEntity.class, created.getId()));
                    current.runInTransaction(em -> em.find(AgentEntity.class, created.getId()).setCode("edited"));
                    var edited = current.callInTransaction(em -> em.find(AgentEntity.class, created.getId()));
                    assertEquals(saved.getCreateAt(), edited.getCreateAt());
                    assertTrue(edited.getUpdateAt().isAfter(firstEdit.getUpdateAt()));
                }
                assertTrue(db.listUnrunChangeSets(contexts, labels).isEmpty());
            }
        }
    }

    private EntityManagerFactory factory(PostgreSQLContainer postgres, Class<?> mapping) {
        return new PersistenceConfiguration(mapping.getSimpleName())
                .managedClass(mapping)
                .property(PersistenceConfiguration.JDBC_URL, postgres.getJdbcUrl())
                .property(PersistenceConfiguration.JDBC_USER, postgres.getUsername())
                .property(PersistenceConfiguration.JDBC_PASSWORD, postgres.getPassword())
                .property("hibernate.physical_naming_strategy",
                        "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy")
                .createEntityManagerFactory();
    }
}
