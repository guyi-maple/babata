package cc.guyimaple.project.application;

import com.sun.source.tree.ClassTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceLayoutTest extends TreeScanner<Void, Path> {
    private boolean foundType;

    @Test
    void oneNamedTypePerJavaFile() throws IOException {
        Path root = Files.isDirectory(Path.of("application")) ? Path.of(".") : Path.of("..");
        List<Path> sources = new ArrayList<>();
        for (String dir : List.of("application/src", "common/src", "agent/src", "collector/src", "domain/src", "security/src", "model/src", "capability/src", "conversation/src", "api/src")) {
            try (var paths = Files.walk(root.resolve(dir))) {
                paths.filter(path -> path.toString().endsWith(".java")).forEach(sources::add);
            }
        }
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, null, null)) {
            var task = (JavacTask) compiler.getTask(null, files, null, List.of("-proc:none"),
                    null, files.getJavaFileObjectsFromPaths(sources));
            for (var unit : task.parse()) {
                foundType = false;
                scan(unit, Path.of(unit.getSourceFile().toUri()));
            }
        }
    }

    @Override
    public Void visitClass(ClassTree type, Path file) {
        if (!type.getSimpleName().isEmpty()) {
            assertTrue(!foundType, () -> "Move " + type.getSimpleName() + " to a separate file in " + file.getParent());
            foundType = true;
        }
        return super.visitClass(type, file);
    }
}
