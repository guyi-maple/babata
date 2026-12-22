package cc.guyimaple.project.babata.domain;

import java.util.List;
import java.util.Set;

/** 统一识别无需额外授权的工具及旧快照中已下线的引用。 */
public final class BuiltinTools {
    private BuiltinTools() {}

    private static final String RETIRED = "mock.weather@1";
    private static final Set<String> DEFAULTS = Set.of("current.time@1", "web.search@1");

    /** 读取旧配置时忽略已下线工具，不改写不可变的历史版本。 */
    public static List<String> active(List<String> refs) {
        return refs.stream().filter(ref -> !RETIRED.equals(ref)).toList();
    }

    /** 历史计划中的下线引用不再授予任何能力，默认工具也不占用委派授权。 */
    public static boolean implicit(Object ref) {
        return RETIRED.equals(ref) || DEFAULTS.contains(ref);
    }
}
