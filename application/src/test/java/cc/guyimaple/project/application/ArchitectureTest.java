package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.Entity;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.ResolvableType;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 检查模块依赖、持久层边界和组件布局。 */
class ArchitectureTest {
    @Test
    void verifyArchitecture() throws Exception {
        var classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("cc.guyimaple.project");
        assertTrue(classes.contain(Application.class));
        classes().that().resideInAPackage("..babata.domain..").should().onlyDependOnClassesThat()
                .resideInAnyPackage("java..", "..babata.domain..").check(classes);
        noClasses().that().resideInAPackage("cc.guyimaple.project.api..").should().dependOnClassesThat()
                .resideInAnyPackage("java.sql..", "org.springframework.jdbc..", "jakarta.persistence..",
                        "org.springframework.data..", "..repository..", "..entity..").check(classes);
        noClasses().that().resideInAPackage("..controller").should().dependOnClassesThat()
                .resideInAnyPackage("..domain.repository", "..domain.entity", "..service.impl",
                        "org.springframework.data..", "jakarta.persistence..").check(classes);
        noClasses().that().resideInAPackage("..conversation..").should().dependOnClassesThat()
                .resideInAnyPackage("..agent.domain..", "..task..", "..device..", "..orchestration..").check(classes);
        noClasses().that().resideInAnyPackage("..device..", "..orchestration..").should().dependOnClassesThat()
                .resideInAPackage("..task.service.impl").check(classes);
        noClasses().that().resideInAPackage("..common..").should().beAnnotatedWith(Entity.class).check(classes);
        noClasses().that().resideInAPackage("..common..").should().beAssignableTo(JpaRepository.class).check(classes);
        noClasses().that().resideInAPackage("cc.guyimaple.project.api..").should()
                .beAnnotatedWith(RestController.class).check(classes);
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
        var layout = new ModuleLayout();
        verifyModules(classes, layout);
        slices().assignedFrom(layout).should().beFreeOfCycles().check(classes);
    }

    private void verifyModules(JavaClasses classes, ModuleLayout layout) {
        // 同时验证编译后的实际引用，防止借传递依赖绕过 POM 限制。
        for (var type : classes) {
            String source = layout.owner(type);
            assertTrue(source != null, type.getName());
            for (var dependency : type.getDirectDependenciesFromSelf()) {
                String target = layout.owner(dependency.getTargetClass());
                if (target != null) layout.checkEdge(source, target);
            }
        }
        var layered = new java.util.HashSet<>(ModuleLayout.BUSINESS);
        layered.addAll(Set.of("agent", "model", "capability", "security"));
        for (var module : layered) {
            var types = classes.stream().filter(t -> module.equals(layout.owner(t))).toList();
            if (ModuleLayout.BUSINESS.contains(module)) {
                assertTrue(types.stream().anyMatch(t -> t.isAnnotatedWith(SpringBootApplication.class)), module + " 缺启动入口");
            }
            assertTrue(types.stream().anyMatch(t -> t.isAnnotatedWith(RestController.class)), module + " 缺控制器");
            assertTrue(types.stream().anyMatch(t -> t.isAnnotatedWith(Entity.class)), module + " 缺实体");
            assertTrue(types.stream().anyMatch(t -> t.isAssignableTo(JpaRepository.class)), module + " 缺仓库");
            assertTrue(types.stream().anyMatch(t -> t.getPackageName().endsWith(".service.impl")
                    && t.getRawInterfaces().stream().anyMatch(i -> module.equals(layout.owner(i))
                    && i.getPackageName().endsWith(".service"))), module + " 缺服务契约或实现");
        }
    }

    private void verifyEntityFields(Class<?> entity) {
        assertTrue(Arrays.stream(entity.getDeclaredConstructors()).anyMatch(c -> c.getParameterCount() == 0
                && (Modifier.isPublic(c.getModifiers()) || Modifier.isProtected(c.getModifiers()))),
                () -> entity + " 缺少 JPA 所需的无参构造器");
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
