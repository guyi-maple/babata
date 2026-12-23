package cc.guyimaple.project.babata.device.service;

import java.util.*;

/** 账户会议管理与独立的手机上传契约。 */
public interface MeetingService {
    /** 固定设备、用途和授权创建录音请求。 */
    String create(Map<String,String> body);
    /** 列出本账户的会议与证据。 */
    List<Map<String,Object>> list();
    /** 处理上传申请、补签、校验或中止。 */
    Map<String,Object> upload(String session, Map<String,String> body) throws Exception;
    /** 管理资产、失败恢复与送审。 */
    Map<String,Object> action(long id, String action, Map<String,String> body) throws Exception;
}
