package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskProposalEntity;
import cc.guyimaple.project.agent.domain.entity.AgentDraftEntity;
import cc.guyimaple.project.agent.domain.entity.AgentConnectorEntity;
import cc.guyimaple.project.babata.conversation.domain.entity.ConversationEntity;
import cc.guyimaple.project.agent.domain.entity.AgentVersionEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelConnectorEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelRevisionEntity;
import jakarta.persistence.PersistenceConfiguration;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;

/** 验证旧任务、模型配置及已发布智能体升级后仍保留原有引用。 */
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
                // 加密凭据列已存在，一个提供商下的两个模型分别绑定发布版本和草稿。
                try (var models = new Liquibase("db/legacy-models.sql", resources,
                        new JdbcConnection(postgres.createConnection("")))) {
                    models.update(contexts, labels);
                }
                // 在升级前的最后一个版本写入带计时器和未决回执的副本。
                var before = db.listUnrunChangeSets(contexts,labels);
                int index = 0;
                while (!before.get(index).getId().equals("033-retired-sources")) index++;
                db.update(index,contexts,labels);
                try (var fixture = new Liquibase("db/retired.sql", resources,new JdbcConnection(postgres.createConnection("")))) {
                    fixture.update(contexts, labels);
                }
                db.update(contexts, labels);
                db.update(contexts, labels);
                try (var verify = new Liquibase("db/archive-check.sql", resources,new JdbcConnection(postgres.createConnection("")))) {
                    verify.update(contexts,labels);
                }
                assertTrue(db.listUnrunChangeSets(contexts, labels).isEmpty());
            }
            try (var factory = new PersistenceConfiguration("legacy-task")
                    .managedClass(TaskRunEntity.class).managedClass(TaskProposalEntity.class)
                    .managedClass(ModelConnectorEntity.class).managedClass(ModelRevisionEntity.class)
                    .managedClass(AgentVersionEntity.class)
                    .managedClass(AgentConnectorEntity.class).managedClass(ConversationEntity.class).managedClass(AgentDraftEntity.class)
                    .property(PersistenceConfiguration.JDBC_URL, postgres.getJdbcUrl())
                    .property(PersistenceConfiguration.JDBC_USER, postgres.getUsername())
                    .property(PersistenceConfiguration.JDBC_PASSWORD, postgres.getPassword())
                    .property("hibernate.physical_naming_strategy",
                            "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy")
                    .createEntityManagerFactory()) {
                var run = factory.callInTransaction(em -> em.find(TaskRunEntity.class, 301L));
                // 027 只新增提案表，旧任务和运行不能被误认作来自对话的提交。
                assertEquals(201L, run.getTaskId());
                assertNull(factory.callInTransaction(em -> em.find(TaskProposalEntity.class, 201L)));
                assertEquals(101L, run.getOwnerId());
                assertEquals(ExecutionState.SUCCEEDED, run.getState());
                assertEquals("mock@1", run.getVersionSnapshot().get("executor"));
                assertNull(run.getRequestHash());
                factory.runInTransaction(em -> {
                    var version = em.find(AgentVersionEntity.class, 701L);
                    var conversation = em.find(ConversationEntity.class, 801L);
                    var connector = em.find(AgentConnectorEntity.class, conversation.getAgentConnectorId());
                    assertTrue(connector.isAutomatic());
                    assertEquals(version.getId(), connector.getAgentVersionId());
                    assertEquals(version.getAgentId(), connector.getAgentId());
                    var draft = em.find(AgentDraftEntity.class, 702L);
                    assertEquals(501L, version.getModelConnectorId());
                    assertEquals(502L, draft.getModelConnectorId());
                    var first = em.find(ModelConnectorEntity.class, version.getModelConnectorId());
                    var second = em.find(ModelConnectorEntity.class, draft.getModelConnectorId());
                    assertTrue(first.isEnabled());
                    assertFalse(second.isEnabled());
                    assertEquals(first.getRevisionId(), version.getModelRevisionId());
                    var a = em.find(ModelRevisionEntity.class, first.getRevisionId());
                    var b = em.find(ModelRevisionEntity.class, second.getRevisionId());
                    assertEquals("model-a", a.getModelKey());
                    assertEquals("model-b", b.getModelKey());
                    assertEquals("opaque-test-ciphertext", a.getApiKeyCiphertext());
                    assertEquals(a.getApiKeyCiphertext(), b.getApiKeyCiphertext());
                    assertEquals(3L, a.getLegacyProviderVersion());
                    assertEquals(4L, a.getLegacyProfileVersion());
                });
            }
        }
    }
}
