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
    /** 仅返回本人设备的公开状态和权限。 */
    List<Map<String, Object>> list();
    /** 批准模拟站点或永久撤销设备。 */
    void change(long id, boolean revoke);
    /** 验证消息所属会话并提交命令进度或结果。 */
    Map<String, Object> receive(String connection, long id, String type, Map<String, Object> payload);
    /** 复核连接有效性并领取一条消息。 */
    Map<String, Object> poll(String connection, long id);
    /** 清理当前连接的在线标识。 */
    void disconnect(String connection, long id);
    /** 处理一条已经超时或被取消的命令。 */
    void expire();
    /** 用户确认指定设备声明的能力后授予权限。 */
    void change(long id, boolean revoke, String scope);
}
