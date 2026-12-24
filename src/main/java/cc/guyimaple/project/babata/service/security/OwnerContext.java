package cc.guyimaple.project.babata.service.security;

/** 提供已认证请求对应的本地账户身份。 */
public interface OwnerContext {

    /** 根据认证令牌的签发方和主体解析账户，首次访问时注册。 */
    Long currentId();
}
