package cc.guyimaple.project.babata.capability.exception.resource;

/** 隔离外部错误详情，仅向上游传递固定错误码。 */
public final class ResourceFailure extends RuntimeException {
    /** 使用受控错误码，避免保留携带地址、输入或凭据的协议异常。 */
    public ResourceFailure(String code) {
        super(code);
    }
}
