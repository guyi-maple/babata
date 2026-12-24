package cc.guyimaple.project.application;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 以 Maven 源码目录确定类型归属，避免包名相近或同模块多包导致边界误判。 */
final class ModuleLayout implements SliceAssignment {
    static final Path ROOT = Files.isDirectory(Path.of("application")) ? Path.of(".") : Path.of("..");
    static final Set<String> BUSINESS = Set.of("task", "conversation");
    private static final Set<String> FEATURES = Set.of("agent", "api", "capability", "collector", "common",
            "task-sdk-starter", "domain", "event", "model", "security");
    private final Map<String, String> owners = new HashMap<>();

    static List<Path> modules() throws Exception {
        var result = new ArrayList<Path>();
        var modules = pom(ROOT).getElementsByTagName("module");
        for (int i = 0; i < modules.getLength(); i++) {
            result.add(ROOT.resolve(modules.item(i).getTextContent().trim()));
        }
        return result;
    }

    private static Element pom(Path dir) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(dir.resolve("pom.xml").toFile()).getDocumentElement();
    }

    ModuleLayout() throws Exception {
        for (var dir : modules()) {
            String name = dir.getFileName().toString();
            assertTrue(FEATURES.contains(name) || BUSINESS.contains(name) || "application".equals(name),
                    () -> "新模块需声明职责 " + name);
            // 即使没有 Java 引用，也禁止直接声明业务模块依赖。
            var dependencies = pom(dir).getElementsByTagName("dependency");
            for (int i = 0; i < dependencies.getLength(); i++) {
                var dependency = (Element) dependencies.item(i);
                var group = dependency.getElementsByTagName("groupId").item(0).getTextContent().trim();
                if (Set.of("cc.guyimaple.project.babata", "${project.groupId}", "${project.parent.groupId}").contains(group)) {
                    checkEdge(name, dependency.getElementsByTagName("artifactId").item(0).getTextContent().trim());
                }
            }
            Path root = dir.resolve("src/main/java");
            try (var paths = Files.walk(root)) {
                for (var file : paths.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String type = root.relativize(file).toString().replace(java.io.File.separatorChar, '.');
                    assertNull(owners.put(type.substring(0, type.length() - 5), name), type);
                }
            }
        }
    }

    void checkEdge(String source, String target) {
        if (source.equals(target) || source.equals("application")) return;
        assertTrue(FEATURES.contains(target), () -> source + " 禁止直接依赖 " + target);
    }

    String owner(JavaClass type) {
        return owners.get(type.getName().split("[$]", 2)[0]);
    }

    /** 将编译产生的内部类与顶级类归入同一个 Maven 模块。 */
    @Override
    public SliceIdentifier getIdentifierOf(JavaClass type) {
        String name = owner(type);
        return name == null ? SliceIdentifier.ignore() : SliceIdentifier.of(name);
    }

    /** 在循环依赖报告中标识分组依据。 */
    @Override
    public String getDescription() {
        return "Maven 模块";
    }
}
