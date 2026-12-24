package cc.guyimaple.project.babata.device.service;

import cc.guyimaple.project.babata.common.domain.DeviceConnector;
import java.util.*;

/** 管理用户设备、独立设备身份及双向消息。 */
public interface DeviceService extends DeviceConnector {
    /** 签发单次配对码。 */
    Map<String, Object> ticket();
    /** 校验短期票据并颁发设备凭据。 */
    Map<String, Object> link(String ticket, String name);
    /** 原子轮换刷新凭据。 */
    Map<String, Object> refresh(String secret);
    /** 仅变更本人未撤销设备的调用授权。 */
    void enable(long id, boolean enabled);
    /** 列出当前账户指定设备可选的本机工具。 */
    List<String> acpTools(long id);
    /** 保存本人设备待下发的网站规则，拒绝修改本机锁定的列表。 */
    void updateSites(long id, List<String> sites);
    /** 撤销设备及其凭据。 */
    void revoke(long id);
}
