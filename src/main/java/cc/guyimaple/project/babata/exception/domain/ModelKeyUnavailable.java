package cc.guyimaple.project.babata.exception.domain;

/** 部署未配置模型凭据主密钥，暂时无法安全读写 API Key。 */
public final class ModelKeyUnavailable extends RuntimeException {
}
