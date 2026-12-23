package cc.guyimaple.babata.phone;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.widget.*;

/** 用户核对服务器、录音用途和参与者授权的本机入口。 */
public class MainActivity extends Activity {
    private Phone phone;
    private TextView status;
    private CheckBox consent;
    private String selected;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable render = new Runnable() {
        /** 界面仅展示当前请求，切换请求后重置同意选项。 */
        public void run() {
            if (!phone.command().equals(selected)) {
                selected=phone.command();
                consent.setChecked(false);
            }
            status.setText(phone.description());
            handler.postDelayed(this,600);
        }
    };

    private void button(LinearLayout box,String label,Runnable action) {
        var button = new Button(this);
        button.setText(label);
        button.setOnClickListener(v -> action.run());
        box.addView(button);
    }

    /** 建立配对、权限确认、录音及删除入口。 */
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        phone=(Phone)getApplication();
        var scroll=new ScrollView(this);
        var box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40,64,40,40);
        scroll.addView(box);
        setContentView(scroll);
        var heading=new TextView(this);
        heading.setText("Babata  ·  会议录音");
        heading.setTextSize(25);
        box.addView(heading);
        var server=new EditText(this);
        server.setHint("https://服务地址");
        server.setText(phone.get("base"));
        box.addView(server);
        var ticket=new EditText(this);
        ticket.setHint("一次性配对码");
        ticket.setInputType(129);
        box.addView(ticket);
        button(box,"核对并配对",()-> {
            String url=server.getText().toString().trim();
            String code=ticket.getText().toString().trim();
            new AlertDialog.Builder(this).setMessage("允许 "+url+" 请求会议录音？每次仍需本机确认。")
                    .setPositiveButton("配对",(d,i)->{ticket.setText("");phone.pair(url,code);})
                    .setNegativeButton("取消",null).show();
        });
        status=new TextView(this);
        status.setTextSize(17);
        status.setPadding(0,32,0,32);
        box.addView(status);
        consent=new CheckBox(this);
        consent.setText("参与者均已同意录制、上传及上述处理范围");
        box.addView(consent);
        button(box,"确认并开始录音",()-> {
            if (!ready()) return;
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED ||
                    Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
                requestPermissions(Build.VERSION.SDK_INT>=33 ?
                        new String[]{Manifest.permission.RECORD_AUDIO,Manifest.permission.POST_NOTIFICATIONS} :
                        new String[]{Manifest.permission.RECORD_AUDIO},1);
                consent.setChecked(false);
                return;
            }
            if (!getSystemService(NotificationManager.class).areNotificationsEnabled()) {
                Toast.makeText(this,"请先启用通知",Toast.LENGTH_LONG).show();
                return;
            }
            try {
                startForegroundService(new Intent(this,Recorder.class).putExtra("command",selected));
                consent.setChecked(false);
            } catch (RuntimeException e) { phone.notice="无法启动，请在前台检查权限后重试"; }
        });
        button(box,"选择已有 WAV（16 kHz 单声道）",()-> {
            if (ready()) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*"),2);
        });
        button(box,"本机停止并上传",()->phone.stop(false));
        button(box,"拒绝或取消并删除未上传文件",()->phone.stop(true));
    }

    private boolean ready() {
        if (consent.isChecked() && phone.pending(selected)) return true;
        Toast.makeText(this,"请核对待处理请求并勾选参与者同意",Toast.LENGTH_LONG).show();
        return false;
    }

    /** 只读取用户主动选择的单个文件。 */
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request==2 && result==RESULT_OK && data!=null && ready()) phone.pick(selected,data.getData());
        consent.setChecked(false);
    }

    /** 前台恢复时刷新请求。 */
    @Override protected void onResume() { super.onResume(); handler.post(render); }

    /** 离开界面后停止界面刷新，录音由服务持有。 */
    @Override protected void onPause() { handler.removeCallbacks(render); super.onPause(); }
}
