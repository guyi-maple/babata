package cc.guyimaple.project.application;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;

/** 按业务包归类生产代码，供架构测试检查依赖方向和循环引用。 */
final class BusinessPackages implements SliceAssignment {
    private static final String ROOT = "cc.guyimaple.project.";

    static String owner(JavaClass type) {
        String name = type.getPackageName();
        if (!name.startsWith(ROOT)) return null;
        if (!name.startsWith(ROOT + "babata.")) return name.substring(ROOT.length()).split("[.]", 2)[0];
        String relative = name.substring((ROOT + "babata.").length());
        // 共享领域类型按整体检查，其余类型取技术分层之后的业务包名。
        if (relative.equals("domain") || relative.startsWith("domain.")) return "domain";
        String path = relative.startsWith("service.impl.")
                ? relative.substring("service.impl.".length()) : relative.substring(relative.indexOf('.') + 1);
        String group = path.split("[.]", 2)[0];
        // 设备、编排和任务共用运行状态与事务边界。
        return switch (group) {
            case "device", "orchestration" -> "task";
            default -> group;
        };
    }

    /** 对项目内的业务包分组，排除第三方依赖。 */
    @Override
    public SliceIdentifier getIdentifierOf(JavaClass type) {
        String group = owner(type);
        return group == null ? SliceIdentifier.ignore() : SliceIdentifier.of(group);
    }

    /** 在架构检查报告中说明分组依据。 */
    @Override
    public String getDescription() {
        return "业务包";
    }
}
