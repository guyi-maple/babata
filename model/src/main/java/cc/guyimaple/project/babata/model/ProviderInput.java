package cc.guyimaple.project.babata.model;

/** 封装提供方名称、受信地址及账户内的密钥别名。 */
public record ProviderInput(String name, String baseUrl, String secretRef) {}
