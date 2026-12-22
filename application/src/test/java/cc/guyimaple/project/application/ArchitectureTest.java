package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.Entity;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 检查模块依赖、持久层边界和组件布局。 */
class ArchitectureTest {
    @Test
    void verifyArchitecture() {
        var classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("cc.guyimaple.project");
        assertTrue(classes.contain(Application.class));
        classes().that().resideInAPackage("..babata.domain..").should().onlyDependOnClassesThat()
                .resideInAnyPackage("java..", "..babata.domain..").check(classes);
        noClasses().that().resideInAPackage("cc.guyimaple.project.api..").should().dependOnClassesThat()
                .resideInAnyPackage("java.sql..", "org.springframework.jdbc..", "jakarta.persistence..",
                        "org.springframework.data..", "..repository..", "..entity..").check(classes);
        // 对所有生产模块执行持久化边界检查，避免在服务中重新引入直接查询。
        noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("java.sql..", "org.springframework.jdbc..").check(classes);
        classes().that().areAnnotatedWith(Entity.class).should().resideInAPackage("..domain.entity")
                .andShould().beAssignableTo(SuperEntity.class).check(classes);
        classes().that().areAssignableTo(JpaRepository.class).should()
                .resideInAPackage("..domain.repository").check(classes);
        classes().that().areAnnotatedWith(RestController.class).should().resideInAPackage("..controller").check(classes);
        // 控制器中的项目依赖只允许服务契约，防止绕过接口注入实现类。
        for (var type : classes) {
            if (type.isAnnotatedWith(Entity.class)) verifyEntityFields(type.reflect());
            if (type.isAssignableTo(JpaRepository.class)) verifyQueries(type.reflect());
            if (!type.isInterface() && type.getRawInterfaces().stream()
                    .anyMatch(contract -> contract.getPackageName().endsWith(".service"))) {
                assertTrue(type.getPackageName().endsWith(".service.impl"),
                        () -> type.getName() + " 必须放入服务实现包");
            }
            if (!type.isAnnotatedWith(RestController.class)) continue;
            for (var field : type.getFields()) {
                var dependency = field.getRawType();
                if (field.getModifiers().contains(JavaModifier.STATIC)
                        || !dependency.getName().startsWith("cc.guyimaple.project.")) continue;
                assertTrue(dependency.isInterface() && dependency.getPackageName().endsWith(".service"),
                        () -> field.getFullName() + " 必须依赖服务接口");
            }
        }
        // 原有规则将 babata 子包视为一个整体，单独检查内部各模块。
        slices().matching("cc.guyimaple.project.babata.(*)..").should().beFreeOfCycles().check(classes);
        slices().matching("cc.guyimaple.project.(*)..").should().beFreeOfCycles().check(classes);
    }

    private void verifyEntityFields(Class<?> entity) {
        for (var field : entity.getDeclaredFields()) {
            var type = field.getType();
            assertTrue(!type.isArray(), () -> field + " 禁止使用数组");
            if (!Collection.class.isAssignableFrom(type) && !Map.class.isAssignableFrom(type)) continue;
            assertTrue(type == Set.class || type == List.class || type == Map.class,
                    () -> field + " 必须声明为 Set、List 或 Map");
            var mapping = field.getAnnotation(JdbcTypeCode.class);
            assertTrue(mapping != null && mapping.value() == SqlTypes.JSON,
                    () -> field + " 必须使用 @JdbcTypeCode(SqlTypes.JSON)");
        }
    }

    private void verifyQueries(Class<?> repository) {
        var idType = ResolvableType.forClass(repository).as(JpaRepository.class).getGeneric(1);
        assertTrue(idType.resolve() == Long.class, () -> repository + " 必须使用 Long 主键");
        // 只检查本项目声明的查询，框架内置方法不参与返回值约束。
        for (var method : repository.getDeclaredMethods()) {
            if (method.isSynthetic() || method.getReturnType() == void.class) continue;
            var result = ResolvableType.forMethodReturnType(method);
            var raw = method.getReturnType();
            if (raw == Optional.class || Collection.class.isAssignableFrom(raw) || Slice.class.isAssignableFrom(raw)) {
                result = result.getGeneric(0);
            }
            assertTrue(result.resolve(Object.class).isAnnotationPresent(Entity.class),
                    () -> method + " 应返回实体或包装实体的类型");
        }
    }
}
