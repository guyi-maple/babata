package cc.guyimaple.project.babata.security.domain;

/** 定义通过不透明别名获取账户凭据的方式。 */
public interface SecretResolver {
    /** 在当前账户命名空间内查找凭据，缺失时拒绝调用。 */
    String resolve(SecretRef reference);
}
