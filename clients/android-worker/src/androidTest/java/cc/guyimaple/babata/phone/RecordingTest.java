package cc.guyimaple.babata.phone;

import android.app.*;
import android.content.*;
import android.os.*;
import android.Manifest;
import android.content.pm.PackageManager;
import java.io.RandomAccessFile;
import java.util.function.BooleanSupplier;

/** 在隔离模拟器上检查未授权拒绝、前台通知、本地停止与取消删除。 */
public class RecordingTest extends Instrumentation {
    private boolean granted;

    /** 由测试命令明确选择是否已经授予麦克风访问权限。 */
    @Override public void onCreate(Bundle args) {
        granted="yes".equals(args.getString("granted"));
        start();
    }

    private void await(BooleanSupplier check) {
        for(int i=0;i<300;i++) {
            if (check.getAsBoolean()) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("等待手机状态超时");
    }

    /** 仅注入本地请求，测试中不配置服务器地址，也不会上传录音。 */
    @Override public void onStart() {
        var output=new Bundle();
        try {
            var activity=startActivitySync(new Intent(getTargetContext(),MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            var phone=(Phone)activity.getApplication();
            if (phone.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED != granted)
                throw new AssertionError("权限与场景不一致");
            var prefs=phone.getSharedPreferences("phone",Context.MODE_PRIVATE);
            if (prefs.contains("refresh")) throw new AssertionError("仅限未配对测试环境");
            var session=Phone.class.getDeclaredField("session");
            session.setAccessible(true);
            session.set(phone,"fixture");
            var ping=Phone.class.getDeclaredField("ping");
            ping.setAccessible(true);
            ping.setLong(phone,Long.MAX_VALUE);
            for(int i=0;i<(granted?2:1);i++) {
                prefs.edit().putString("command","99").putString("state","USER_ACTION_REQUIRED")
                        .putString("deadline",java.time.Instant.now().plusSeconds(180).toString()).commit();
                var start=new Intent(phone,Recorder.class).putExtra("command","99");
                phone.startForegroundService(start);
                if (!granted) {
                    await(()->"FAILED".equals(phone.state()) || phone.notice.contains("权限"));
                    if (phone.file().exists() || phone.recorder!=null) throw new AssertionError("未授权采集");
                    break;
                }
                var nm=phone.getSystemService(NotificationManager.class);
                await(()->phone.recorder!=null && phone.file().length()>44 && nm.getActiveNotifications().length>0);
                if (i==0) nm.getActiveNotifications()[0].getNotification().actions[0].actionIntent.send();
                else phone.stop(true);
                await(()->phone.recorder==null && !"RECORDING".equals(phone.state()));
                if (i==0) {
                    if (!phone.state().equals("UPLOADING")) throw new AssertionError("停止未保存");
                    try (var f=new RandomAccessFile(phone.file(),"r")) {
                        if (f.readInt()!=0x52494646 || f.length()<=44) throw new AssertionError("无有效录音");
                    }
                    phone.file().delete();
                } else if (phone.file().exists()) throw new AssertionError("取消未删除");
            }
            prefs.edit().clear().commit();
            output.putString("result","PASS");
            finish(Activity.RESULT_OK,output);
        } catch(Throwable e) {
            output.putString("result",e.toString());
            finish(Activity.RESULT_CANCELED,output);
        }
    }
}
