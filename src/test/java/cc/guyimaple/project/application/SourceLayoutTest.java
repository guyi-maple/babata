package cc.guyimaple.project.application;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.DocTrees;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.lang.model.element.Modifier;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 解析项目源码并检查具名类型的文件布局。 */
class SourceLayoutTest extends TreePathScanner<Void, Path> {
    private boolean foundType;
    private DocTrees docs;

    @Test
    void verifySourceLayoutAndDocumentation() throws Exception {
        List<Path> sources = new ArrayList<>();
        try (var paths = Files.walk(Path.of("src"))) {
            paths.filter(path -> path.toString().endsWith(".java")).forEach(sources::add);
        }
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, null, null)) {
            var task = (JavacTask) compiler.getTask(null, files, null, List.of("-proc:none"),
                    null, files.getJavaFileObjectsFromPaths(sources));
            docs = DocTrees.instance(task);
            for (var unit : task.parse()) {
                foundType = false;
                var file = Path.of(unit.getSourceFile().toUri());
                assertTrue(file.getParent().endsWith(unit.getPackageName().toString().replace('.', '/')),
                        () -> file + " 的目录与声明包名不一致");
                scan(unit, file);
            }
        }
    }

    /** 检查字段、构造器参数和方法参数等位置，防止绕过配置实体注入配置值。 */
    @Override
    public Void visitAnnotation(AnnotationTree annotation, Path file) {
        String name = annotation.getAnnotationType().toString();
        String springValue = "org.springframework.beans.factory.annotation.Value";
        boolean imported = name.equals("Value") && getCurrentPath().getCompilationUnit().getImports().stream()
                .map(entry -> entry.getQualifiedIdentifier().toString())
                .anyMatch(type -> type.equals(springValue) || type.equals("org.springframework.beans.factory.annotation.*"));
        assertTrue(!imported && !name.equals(springValue),
                () -> file + " 必须通过 @ConfigurationProperties 配置实体加载配置");
        return super.visitAnnotation(annotation, file);
    }

    /** 遍历类型声明并拒绝同文件中的额外具名类型。 */
    @Override
    public Void visitClass(ClassTree type, Path file) {
        if (!type.getSimpleName().isEmpty()) {
            assertTrue(!foundType, () -> "Move " + type.getSimpleName() + " to a separate file in " + file.getParent());
            // Lombok 注解只保留在源码中，编译后的反射无法验证。
            var annotations = type.getModifiers().getAnnotations().stream()
                    .map(a -> a.getAnnotationType().toString()).toList();
            if (annotations.contains("Entity") || annotations.contains("jakarta.persistence.Entity")) {
                assertTrue(annotations.contains("Data") || annotations.contains("lombok.Data"),
                        () -> file + " 缺少 @Data");
            }
            foundType = true;
            requireDocumentation(file, type.getSimpleName().toString());
        }
        return super.visitClass(type, file);
    }

    /** 检查公开方法和接口隐式公开的方法，排除构造器。 */
    @Override
    public Void visitMethod(MethodTree method, Path file) {
        var parent = getCurrentPath().getParentPath().getLeaf().getKind();
        boolean contract = parent == Tree.Kind.INTERFACE || parent == Tree.Kind.ANNOTATION_TYPE;
        if (method.getReturnType() != null && (contract || method.getModifiers().getFlags().contains(Modifier.PUBLIC))) {
            requireDocumentation(file, method.getName().toString());
        }
        // 排除空构造器、委托构造器以及带校验或防御性复制的构造器。
        if (method.getReturnType() == null && method.getBody() != null && !method.getParameters().isEmpty()) {
            var statements = method.getBody().getStatements();
            var parameters = method.getParameters().stream().map(p -> p.getName().toString()).toList();
            boolean direct = !statements.isEmpty() && statements.stream().allMatch(statement ->
                    statement instanceof ExpressionStatementTree expression
                    && expression.getExpression() instanceof AssignmentTree assignment
                    && assignment.getExpression() instanceof IdentifierTree id
                    && parameters.contains(id.getName().toString())
                    && (assignment.getVariable() instanceof IdentifierTree
                        || assignment.getVariable().toString().startsWith("this.")));
            assertTrue(!direct, () -> file + " 纯赋值构造器应使用 @RequiredArgsConstructor");
        }
        return super.visitMethod(method, file);
    }

    private void requireDocumentation(Path file, String name) {
        // 使用源码注释检查，避免将注解、普通注释或单独的继承标记误判为说明。
        var comment = docs.getDocComment(getCurrentPath());
        assertTrue(comment != null && comment.codePoints().anyMatch(c ->
                        Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN),
                () -> file + " 中的 " + name + " 缺少中文 Javadoc");
    }
}
