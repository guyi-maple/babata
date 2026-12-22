package cc.guyimaple.project.babata;

/** 提供采集模块的命令行启动示例。 */
public class Main {
    /** 打印欢迎信息并依次输出五个示例计数。 */
    public static void main(String[] args) {
        System.out.println("Hello and welcome!");

        for (int i = 1; i <= 5; i++) {
            System.out.println("i = " + i);
        }
    }
}
