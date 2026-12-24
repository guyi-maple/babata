package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.Application;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.PackageMatcher;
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

/** 检查业务包依赖、持久层边界和组件布局。 */
class ArchitectureTest {
    private static final String ROOT = "cc.guyimaple.project.babata.";
    private static final String MODULE = ROOT + "*.";

    private static final PackageMatcher SERVICE = PackageMatcher.of(MODULE + "service..");
    private static final PackageMatcher IMPLEMENTATION = PackageMatcher.of(MODULE + "service.impl..");

    private static boolean serviceContract(JavaClass type) {
        return type.isInterface() && SERVICE.matches(type.getPackageName())
                && !IMPLEMENTATION.matches(type.getPackageName());
    }

    @Test
    void verifyArchitecture() {
        var classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("cc.guyimaple.project");
        assertTrue(classes.contain(Application.class));
        assertTrue(Application.class.isAnnotationPresent(SpringBootApplication.class));
        assertTrue(classes.stream().filter(type -> type.isAnnotatedWith(SpringBootApplication.class)).count() == 1,
                "单体应用只保留一个启动入口");
        // 技术分层必须位于模块内，避免新增类型又回到根包下。
        noClasses().should().resideInAnyPackage(ROOT + "domain..", ROOT + "web..", ROOT + "service..").check(classes);
        // 纯领域模型与枚举保持独立，持久化和数据传输类型可使用各自的框架。
        classes().that().areEnums().should().resideInAPackage(MODULE + "domain.enums..").check(classes);
        noClasses().that().resideInAPackage(MODULE + "domain..").should().dependOnClassesThat()
                .resideInAPackage(MODULE + "web..").check(classes);
        classes().that().resideInAnyPackage(MODULE + "domain", MODULE + "domain.enums..")
                .should().onlyDependOnClassesThat()
                .resideInAnyPackage("java..", MODULE + "domain", MODULE + "domain.enums..").check(classes);
        noClasses().that().resideInAPackage("..api..").should().dependOnClassesThat()
                .resideInAnyPackage("java.sql..", "org.springframework.jdbc..", "jakarta.persistence..",
                        "org.springframework.data..", "..repository..", "..entity..").check(classes);
        noClasses().that().resideInAPackage(MODULE + "web..").should().dependOnClassesThat()
                .resideInAnyPackage(MODULE + "domain.repository..", MODULE + "domain.entity..", MODULE + "service.impl..",
                        "org.springframework.data..", "jakarta.persistence..").check(classes);
        noClasses().that().resideInAPackage("..conversation..").should().dependOnClassesThat()
                .resideInAnyPackage(ROOT + "agent.domain.entity..", ROOT + "agent.domain.repository..", "..task..", "..device..", "..orchestration..").check(classes);
        noClasses().that().resideInAnyPackage("..device..", "..orchestration..").should().dependOnClassesThat()
                .resideInAPackage(ROOT + "task.service.impl..").check(classes);
        noClasses().that().resideInAPackage("..common..").should().beAnnotatedWith(Entity.class).check(classes);
        noClasses().that().resideInAPackage("..common..").should().beAssignableTo(JpaRepository.class).check(classes);
        noClasses().that().resideInAPackage("..api..").should()
                .beAnnotatedWith(RestController.class).check(classes);
        // 对生产代码执行持久化边界检查，避免在服务中重新引入直接查询。
        noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("java.sql..", "org.springframework.jdbc..").check(classes);
        classes().that().areAnnotatedWith(Entity.class).should().resideInAPackage(MODULE + "domain.entity..")
                .andShould().beAssignableTo(SuperEntity.class).check(classes);
        classes().that().areAssignableTo(JpaRepository.class).should()
                .resideInAPackage(MODULE + "domain.repository..").check(classes);
        classes().that().areAnnotatedWith(RestController.class).should().resideInAPackage(MODULE + "web.controller..").check(classes);
        classes().that().areAnnotatedWith(org.springframework.stereotype.Service.class).should()
                .resideInAPackage(MODULE + "service.impl..").check(classes);
        classes().that().areAnnotatedWith(org.springframework.context.annotation.Configuration.class).should()
                .resideInAPackage(MODULE + "config..").check(classes);
        classes().that().areAssignableTo(RuntimeException.class).should()
                .resideInAPackage(MODULE + "exception..").check(classes);
        classes().that().areInterfaces().and().haveSimpleNameEndingWith("Service").should()
                .resideInAPackage(MODULE + "service..").check(classes);
        // 控制器中的项目依赖只允许服务契约，防止绕过接口注入实现类。
        for (var type : classes) {
            if (type.isAnnotatedWith(Entity.class)) verifyEntityFields(type.reflect());
            if (type.isAssignableTo(JpaRepository.class)) verifyQueries(type.reflect());
            if (!type.isInterface() && type.getRawInterfaces().stream()
                    .anyMatch(ArchitectureTest::serviceContract)) {
                assertTrue(IMPLEMENTATION.matches(type.getPackageName()),
                        () -> type.getName() + " 必须放入服务实现包");
            }
            if (!type.isAnnotatedWith(RestController.class)) continue;
            for (var field : type.getFields()) {
                var dependency = field.getRawType();
                if (field.getModifiers().contains(JavaModifier.STATIC)
                        || !dependency.getName().startsWith("cc.guyimaple.project.")) continue;
                assertTrue(serviceContract(dependency),
                        () -> field.getFullName() + " 必须依赖服务接口");
            }
        }
        verifyPackages(classes);
        slices().assignedFrom(new BusinessPackages()).should().beFreeOfCycles().check(classes);
    }

    private void verifyPackages(JavaClasses classes) {
        // 共用代码与另一业务的实现均不能直接依赖任务、会话或应用启动层。
        for (var type : classes) {
            String source = BusinessPackages.owner(type);
            if ("application".equals(source)) continue;
            for (var dependency : type.getDirectDependenciesFromSelf()) {
                String target = BusinessPackages.owner(dependency.getTargetClass());
                if (target == null || source.equals(target)) continue;
                assertTrue(!Set.of("application", "task", "conversation").contains(target), dependency::getDescription);
            }
        }
        for (var group : Set.of("task", "conversation", "agent", "model", "capability", "security")) {
            var types = classes.stream().filter(t -> group.equals(BusinessPackages.owner(t))).toList();
            assertTrue(types.stream().anyMatch(t -> t.isAnnotatedWith(RestController.class)), group + " 缺控制器");
            assertTrue(types.stream().anyMatch(t -> t.isAnnotatedWith(Entity.class)), group + " 缺实体");
            assertTrue(types.stream().anyMatch(t -> t.isAssignableTo(JpaRepository.class)), group + " 缺仓库");
            assertTrue(types.stream().anyMatch(t -> IMPLEMENTATION.matches(t.getPackageName())
                    && t.getRawInterfaces().stream().anyMatch(i -> group.equals(BusinessPackages.owner(i))
                    && serviceContract(i))), group + " 缺服务契约或实现");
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
