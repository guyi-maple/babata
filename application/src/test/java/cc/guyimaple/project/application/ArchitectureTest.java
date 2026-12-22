package cc.guyimaple.project.application;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchitectureTest {
    @Test
    void modulesAreAcyclic() {
        var classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("cc.guyimaple.project");
        assertTrue(classes.contain(Application.class));
        classes().that().resideInAPackage("..babata.domain..").should().onlyDependOnClassesThat()
                .resideInAnyPackage("java..", "..babata.domain..").check(classes);
        noClasses().that().resideInAPackage("cc.guyimaple.project.api..").should().dependOnClassesThat()
                .resideInAnyPackage("java.sql..", "org.springframework.jdbc..", "jakarta.persistence..",
                        "org.springframework.data..", "..repository..", "..entity..").check(classes);
        slices().matching("cc.guyimaple.project.(*)..").should().beFreeOfCycles().check(classes);
    }
}
