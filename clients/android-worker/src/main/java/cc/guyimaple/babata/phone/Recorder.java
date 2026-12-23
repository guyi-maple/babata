package cc.guyimaple.babata.phone;

import android.app.*;
import android.content.Intent;
import android.media.*;
import android.os.IBinder;
import java.io.*;
import java.nio.*;

/** 仅接受本机 Activity 的录音请求，通知停止不依赖网络。 */
public class Recorder extends Service {
    private volatile boolean stopping,cancel;
    private static final String CHANNEL="meeting";

    /** 停止入口优先于任何网络操作，重复启动不再申请麦克风。 */
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        var phone=(Phone)getApplication();
        if ("stop".equals(intent.getAction())) {
            stopCapture(false);
            if (phone.recorder==null) stopSelf();
            return START_NOT_STICKY;
        }
        synchronized(phone) {
            if (phone.recorder!=null) return START_NOT_STICKY;
            if (!phone.pending(intent.getStringExtra("command"))) {
                stopSelf();
                return START_NOT_STICKY;
            }
            var nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"会议录音",NotificationManager.IMPORTANCE_DEFAULT));
            var stop=PendingIntent.getService(this,0,new Intent(this,Recorder.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
            var open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
            try {
                if (nm.getNotificationChannel(CHANNEL).getImportance()==NotificationManager.IMPORTANCE_NONE)
                    throw new SecurityException();
                startForeground(1,new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now)
                        .setContentTitle("Babata 正在录音").setContentText("点按停止后上传会议录音")
                        .setContentIntent(open).setOngoing(true)
                        .addAction(new Notification.Action.Builder(null,"停止",stop).build()).build());
                phone.begin("RECORDING");
                phone.recorder=this;
                new Thread(()->capture(phone),"meeting-audio").start();
            } catch(RuntimeException denied) {
                phone.notice="请检查麦克风和通知权限后重试";
                stopSelf();
            }
        }
        return START_NOT_STICKY;
    }

    private void capture(Phone phone) {
        AudioRecord mic=null;
        String result="FAILED";
        try (var out=new RandomAccessFile(phone.file(),"rw")) {
            int channel=AudioFormat.CHANNEL_IN_MONO, format=AudioFormat.ENCODING_PCM_16BIT;
            int size=Math.max(8192,AudioRecord.getMinBufferSize(16000,channel,format));
            mic=new AudioRecord(MediaRecorder.AudioSource.MIC,16000,channel,format,size);
            mic.startRecording();
            if (mic.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING) throw new IOException();
            out.setLength(0);
            out.seek(44);
            byte[] data=new byte[size];
            int bytes=0;
            while (!stopping && bytes+size+44<=268435456) {
                int n=mic.read(data,0,size);
                if (n<=0) throw new IOException();
                out.write(data,0,n);
                bytes+=n;
            }
            mic.stop();
            if (bytes>0 && !cancel) {
                out.seek(0);
                out.write(header(bytes));
                out.getFD().sync();
                result="UPLOADING";
            }
        } catch(Exception e) { phone.notice="录音失败，请检查系统权限和存储空间"; }
        finally {
            if (mic!=null) mic.release();
            synchronized(phone) {
                phone.recorder=null;
                phone.finish(cancel?"CANCELLED":result);
            }
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    static byte[] header(int size) {
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x46464952).putInt(size+36).putInt(0x45564157).putInt(0x20746d66)
                .putInt(16).putShort((short)1).putShort((short)1).putInt(16000).putInt(32000)
                .putShort((short)2).putShort((short)16).putInt(0x61746164).putInt(size).array();
    }

    void stopCapture(boolean discard) {
        if (discard) cancel=true;
        stopping=true;
    }

    /** 服务销毁时终止采集，不尝试后台重启。 */
    @Override public void onDestroy() { stopCapture(true); super.onDestroy(); }

    /** 录音服务不提供绑定接口。 */
    @Override public IBinder onBind(Intent intent) { return null; }
}
