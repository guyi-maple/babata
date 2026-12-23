package cc.guyimaple.babata.phone;

import android.speech.RecognizerIntent;
import android.app.*;
import android.content.*;
import android.os.*;
import android.widget.*;

/** 由用户确认配对与每次语音输入的本机入口。 */
public class MainActivity extends Activity {
    private Phone phone;
    private TextView status;
    private String listening;
    private String selected;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable render = new Runnable() {
        /** 界面仅展示当前请求。 */
        public void run() {
            selected = phone.command();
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

    /** 建立配对和语音输入确认界面。 */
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
        heading.setText("Babata  ·  语音输入");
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
            new AlertDialog.Builder(this).setMessage("允许 "+url+" 请求语音输入？每次仍需本机确认。")
                    .setPositiveButton("配对",(d,i)->{ticket.setText("");phone.pair(url,code);})
                    .setNegativeButton("取消",null).show();
        });
        status=new TextView(this);
        status.setTextSize(17);
        status.setPadding(0,32,0,32);
        box.addView(status);
        button(box, "同意并说话", () -> {
            if (!phone.pending(selected) || listening != null) return;
            listening = selected;
            try {
                var intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                startActivityForResult(intent, 1);
            } catch (ActivityNotFoundException e) {
                phone.respond(listening, null);
                listening = null;
            }
        });
        button(box, "拒绝", () -> phone.respond(selected, null));
    }

    /** 将系统识别文字交给原始调用，取消时返回失败。 */
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 1) return;
        var words = result == RESULT_OK && data != null
                ? data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS) : null;
        phone.respond(listening, words == null || words.isEmpty() ? null : words.get(0));
        listening = null;
    }

    /** 前台恢复时刷新请求。 */
    @Override protected void onResume() { super.onResume(); handler.post(render); }

    /** 离开界面后停止界面刷新。 */
    @Override protected void onPause() { handler.removeCallbacks(render); super.onPause(); }
}
