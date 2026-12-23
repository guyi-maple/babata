package cc.guyimaple.project.application;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.DocTrees;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import javax.lang.model.element.Modifier;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 解析各模块源码并检查具名类型的文件布局。 */
class SourceLayoutTest extends TreePathScanner<Void, Path> {
    private boolean foundType;
    private DocTrees docs;

    @Test
    void verifySourceLayoutAndDocumentation() throws IOException {
        Path root = Files.isDirectory(Path.of("application")) ? Path.of(".") : Path.of("..");
        List<Path> sources = new ArrayList<>();
        for (String dir : List.of("application/src", "common/src", "agent/src", "collector/src", "domain/src",
                "security/src", "model/src", "capability/src", "conversation/src", "api/src",
                "task/src", "device/src", "event/src", "orchestration/src")) {
            try (var paths = Files.walk(root.resolve(dir))) {
                paths.filter(path -> path.toString().endsWith(".java")).forEach(sources::add);
            }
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

    /** 遍历类型声明并拒绝同文件中的额外具名类型。 */
    @Override
    public Void visitClass(ClassTree type, Path file) {
        if (!type.getSimpleName().isEmpty()) {
            assertTrue(!foundType, () -> "Move " + type.getSimpleName() + " to a separate file in " + file.getParent());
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
