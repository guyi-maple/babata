package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.agent.domain.entity.AgentConnectorEntity;
import cc.guyimaple.project.babata.agent.domain.entity.AgentDraftEntity;
import cc.guyimaple.project.babata.agent.domain.entity.AgentVersionEntity;
import cc.guyimaple.project.babata.conversation.domain.entity.ConversationEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelConnectorEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelRevisionEntity;
import cc.guyimaple.project.babata.security.domain.entity.AccountEntity;
import cc.guyimaple.project.babata.task.domain.entity.ArchiveEntryEntity;
import cc.guyimaple.project.babata.task.domain.entity.SchedulerGateEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskProposalEntity;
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

/** 验证 PostgreSQL 空库基线、运行所需初始数据与关键实体映射。 */
class TaskMigrationTest {
    @Test
    void initializesEmptyDatabaseAndReappliesSafely() throws Exception {
        var contexts = new Contexts();
        var labels = new LabelExpression();
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            var existing = new AccountEntity();
            existing.setIssuer("migration");
            existing.setOidcSubject("existing-owner");
            try (var resources = new ClassLoaderResourceAccessor();
                 var db = new Liquibase("db/changelog/db.changelog-master.yaml", resources,
                         new JdbcConnection(postgres.createConnection("")))) {
                var pending = db.listUnrunChangeSets(contexts, labels);
                assertEquals("001-baseline", pending.getFirst().getId());
                db.update(1,contexts,labels);
                // 从真实基线写入已有账户，验证追加迁移和重复启动不会清除原数据。
                try (var baseline = mapping(postgres).createEntityManagerFactory()) {
                    baseline.runInTransaction(em -> em.persist(existing));
                }
                assertEquals("002-configuration",db.listUnrunChangeSets(contexts,labels).getFirst().getId());
                db.update(contexts, labels);
                assertTrue(db.listUnrunChangeSets(contexts, labels).isEmpty());
                // 若基线被重复执行，建表或插入调度锁会产生冲突。
                db.update(contexts, labels);
                assertTrue(db.listUnrunChangeSets(contexts, labels).isEmpty());
            }
            try (var factory = mapping(postgres)
                    .managedClass(cc.guyimaple.project.babata.task.domain.entity.ConfigurationEventEntity.class)
                    .managedClass(cc.guyimaple.project.babata.capability.domain.entity.resource.CapabilityDefinitionEntity.class)
                    .managedClass(cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceAccessBindingEntity.class)
                    .managedClass(cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceCapabilityBindingEntity.class)
                    .managedClass(cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceDefinitionEntity.class)
                    .managedClass(cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceEntity.class)
                    .managedClass(cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceHealthEntity.class)
                    .managedClass(cc.guyimaple.project.babata.task.domain.entity.GatewayCallEntity.class)
                    .managedClass(SchedulerGateEntity.class).managedClass(ArchiveEntryEntity.class)
                    .managedClass(TaskRunEntity.class).managedClass(TaskProposalEntity.class)
                    .managedClass(ModelConnectorEntity.class).managedClass(ModelRevisionEntity.class)
                    .managedClass(AgentVersionEntity.class)
                    .managedClass(AgentConnectorEntity.class).managedClass(ConversationEntity.class).managedClass(AgentDraftEntity.class)
                    .createEntityManagerFactory()) {
                factory.runInTransaction(em -> {
                    // 领取步骤前必须存在调度锁，空库没有任务样本和预置连接器。
                    var gate = em.find(SchedulerGateEntity.class, 1L);
                    assertNotNull(gate);
                    assertNotNull(gate.getCreateAt());
                    assertNotNull(gate.getUpdateAt());
                    assertEquals("existing-owner",em.find(AccountEntity.class,existing.getId()).getOidcSubject());
                    for (var type : factory.getMetamodel().getEntities()) {
                        var builder = em.getCriteriaBuilder();
                        var query = builder.createQuery(type.getJavaType());
                        query.from(type.getJavaType());
                        var rows = em.createQuery(query).setMaxResults(2).getResultList();
                        assertEquals(type.getJavaType() == SchedulerGateEntity.class || type.getJavaType() == AccountEntity.class ? 1 : 0, rows.size(), type.getName());
                    }
                });
            }
        }
    }

    private PersistenceConfiguration mapping(PostgreSQLContainer postgres) {
        return new PersistenceConfiguration("babata-baseline")
                    .managedClass(AccountEntity.class)
                    .property("hibernate.hbm2ddl.auto","validate")
                    .property(PersistenceConfiguration.JDBC_URL, postgres.getJdbcUrl())
                    .property(PersistenceConfiguration.JDBC_USER, postgres.getUsername())
                    .property(PersistenceConfiguration.JDBC_PASSWORD, postgres.getPassword())
                    .property("hibernate.physical_naming_strategy",
                            "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy");
    }
}
