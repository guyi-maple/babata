package cc.guyimaple.project.application;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** 检查所有模块的生产源码、依赖和打包输入，迁移历史只允许保留在数据库目录。 */
class CoreBoundaryTest {
    private static final List<String> RETIRED = List.of("recruitment","jobsearch","/recruit","salaryk",
            "重庆后端","求职","java-v1","go-v1","mock-transcript:","模拟转写 ","运行工作流 #",
            "asr.transcribe@","mock.write@","feishu.doc.publish@","comfy.image@","video.compose@",
            "video.montage@","blender.model@","blender.hull@");
    private static final List<String> SAMPLES = List.of("fixture","-demo.json","-sample.json","testconfiguration",
            "securityintegrationtest","/test-classes/","/src/test/");

    @Test
    void productionHasNoScenarioOrFixture() throws Exception {
        for (var module : ModuleLayout.modules()) {
            inspect(module.resolve("pom.xml"),true);
            for (var root : List.of(module.resolve("src/main"),module.resolve("target/classes"))) {
                if (!Files.isDirectory(root)) continue;
                try (var files = Files.walk(root)) {
                    for (var file : files.filter(Files::isRegularFile).toList()) {
                        var relative = root.relativize(file).toString().replace('\\','/');
                        // 保留旧库的增量迁移，禁止用新增资源目录绕过守卫。
                        var resource = relative.startsWith("resources/") ? relative.substring(10) : relative;
                        if (module.getFileName().toString().equals("common") && List.of(
                                "db/changelog/db.changelog-master.yaml",
                                "db/changelog/changes/017-devices.sql",
                                "db/changelog/changes/018-meetings.sql",
                                "db/changelog/changes/030-recruitment.sql",
                                "db/changelog/changes/033-retired-sources.sql").contains(resource)) continue;
                        inspect(file,!relative.endsWith(".class") && !relative.endsWith(".png"));
                    }
                }
            }
        }
    }

    private void inspect(Path file, boolean content) throws Exception {
        var path = file.toString().toLowerCase(Locale.ROOT);
        for (var sample : SAMPLES) assertFalse(path.contains(sample),path);
        var text = content ? new String(Files.readAllBytes(file),java.nio.charset.StandardCharsets.UTF_8)
                .toLowerCase(Locale.ROOT) : "";
        for (var name : RETIRED) assertFalse(path.contains(name) || text.contains(name),file+" 引入了 "+name);
    }
}
