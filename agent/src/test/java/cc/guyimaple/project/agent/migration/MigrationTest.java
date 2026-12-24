package cc.guyimaple.project.agent.migration;

import cc.guyimaple.project.agent.domain.entity.AgentEntity;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证空库初始化、重复启动和智能体主键与审计映射。 */
class MigrationTest {
    @Test
    void initializesAgentsAndReappliesSafely() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            try (var connection = postgres.createConnection("");
                 var resources = new ClassLoaderResourceAccessor();
                 var db = new Liquibase("db/changelog/db.changelog-master.yaml", resources,
                         new JdbcConnection(connection))) {
                var contexts = new Contexts();
                var labels = new LabelExpression();
                db.update(contexts, labels);
                try (var current = factory(postgres)) {
                    // 验证基类的主键生成器和审计字段在实际写入后可读。
                    var created = new AgentEntity();
                    created.setCode("fresh");
                    current.runInTransaction(em -> em.persist(created));
                    assertNotNull(created.getId());
                    // 重复启动必须保留现有记录。
                    db.update(contexts, labels);
                    var saved = current.callInTransaction(em -> em.find(AgentEntity.class, created.getId()));
                    assertEquals("fresh", saved.getCode());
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

    private EntityManagerFactory factory(PostgreSQLContainer postgres) {
        return new PersistenceConfiguration(AgentEntity.class.getSimpleName())
                .managedClass(AgentEntity.class)
                .property("hibernate.hbm2ddl.auto", "validate")
                .property(PersistenceConfiguration.JDBC_URL, postgres.getJdbcUrl())
                .property(PersistenceConfiguration.JDBC_USER, postgres.getUsername())
                .property(PersistenceConfiguration.JDBC_PASSWORD, postgres.getPassword())
                .property("hibernate.physical_naming_strategy",
                        "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy")
                .createEntityManagerFactory();
    }
}
