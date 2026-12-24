package cc.guyimaple.project.babata.task.web.response;

/** 只暴露运行序号与状态，不传输输入、输出和外部目标。 */
public record RunUpdate(long sequence, String state, boolean snapshot) {}
