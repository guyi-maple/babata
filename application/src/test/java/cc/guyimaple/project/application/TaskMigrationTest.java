package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import jakarta.persistence.PersistenceConfiguration;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;

/** 用上一版真实表结构验证新增手动触发能力后仍可读取历史运行。 */
class TaskMigrationTest {
    @Test
    void upgrades009WithoutChangingCompletedRuns() throws Exception {
        var contexts = new Contexts();
        var labels = new LabelExpression();
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            try (var resources = new ClassLoaderResourceAccessor();
                 var db = new Liquibase("db/changelog/db.changelog-master.yaml", resources,
                         new JdbcConnection(postgres.createConnection("")))) {
                // 按变更标识停在 009，避免依赖每个迁移文件内的变更集数量。
                var pending = db.listUnrunChangeSets(contexts, labels);
                int count = 0;
                for (var change : pending) {
                    count++;
                    if ("009-task-run".equals(change.getId())) break;
                }
                assertEquals("009-task-run", pending.get(count - 1).getId());
                db.update(count, contexts, labels);
                try (var fixture = new Liquibase("db/legacy-task.sql", resources,
                        new JdbcConnection(postgres.createConnection("")))) {
                    fixture.update(contexts, labels);
                }
                // 单独验证从 P3 最后一个变更集升级到 P4。
                var rest = db.listUnrunChangeSets(contexts,labels);
                int p3 = 0;
                for (var change : rest) {
                    p3++;
                    if ("017-devices".equals(change.getId())) break;
                }
                db.update(p3,contexts,labels);
                assertEquals("018-meetings",db.listUnrunChangeSets(contexts,labels).getFirst().getId());
                db.update(contexts, labels);
                db.update(contexts, labels);
                assertTrue(db.listUnrunChangeSets(contexts, labels).isEmpty());
            }
            try (var factory = new PersistenceConfiguration("legacy-task")
                    .managedClass(TaskRunEntity.class)
                    .property(PersistenceConfiguration.JDBC_URL, postgres.getJdbcUrl())
                    .property(PersistenceConfiguration.JDBC_USER, postgres.getUsername())
                    .property(PersistenceConfiguration.JDBC_PASSWORD, postgres.getPassword())
                    .property("hibernate.physical_naming_strategy",
                            "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy")
                    .createEntityManagerFactory()) {
                var run = factory.callInTransaction(em -> em.find(TaskRunEntity.class, 301L));
                assertEquals(101L, run.getOwnerId());
                assertEquals(ExecutionState.SUCCEEDED, run.getState());
                assertEquals("mock@1", run.getVersionSnapshot().get("executor"));
                assertNull(run.getRequestHash());
            }
        }
    }
}
