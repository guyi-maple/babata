package cc.guyimaple.project.babata.common;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MigrationTest {
    @Test
    void upgradesExistingAgentsAndReappliesSafely() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            try (var connection = postgres.createConnection("");
                 var resources = new ClassLoaderResourceAccessor();
                 var db = new Liquibase("db/changelog/db.changelog-master.yaml", resources,
                         new JdbcConnection(connection));
                 var sql = connection.createStatement()) {
                var contexts = new Contexts();
                var labels = new LabelExpression();
                db.update(2, contexts, labels);
                sql.executeUpdate("INSERT INTO agent(id, code) VALUES (1, 'legacy')");
                if (!connection.getAutoCommit()) connection.commit();
                db.update(contexts, labels);
                db.update(contexts, labels);
                try (var rows = sql.executeQuery("SELECT code, type FROM agent WHERE id = 1")) {
                    assertTrue(rows.next());
                    assertEquals("legacy", rows.getString("code"));
                }
                assertTrue(db.listUnrunChangeSets(contexts, labels).isEmpty());
            }
        }
    }
}
