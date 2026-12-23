package cc.guyimaple.project.babata.device.service;

import java.util.*;

/** 管理用户设备、独立设备身份及双向消息。 */
public interface DeviceService {
    /** 签发单次配对码。 */
    Map<String, Object> ticket();
    /** 校验短期票据并颁发设备凭据。 */
    Map<String, Object> link(String ticket, String name);
    /** 原子轮换刷新凭据。 */
    Map<String, Object> refresh(String secret);
    /** 仅返回本人设备的公开状态和能力。 */
    List<Map<String, Object>> list();
    /** 保存本人设备待下发的网站规则，拒绝修改本机锁定的列表。 */
    void updateSites(long id, List<String> sites);
    /** 撤销设备及其凭据。 */
    void revoke(long id);
    /** 验证消息所属会话并提交命令进度或结果。 */
    Map<String, Object> receive(String connection, long id, String type, Map<String, Object> payload);
    /** 复核连接有效性并领取一条消息。 */
    Map<String, Object> poll(String connection, long id);
    /** 清理当前连接的在线标识。 */
    void disconnect(String connection, long id);
}
