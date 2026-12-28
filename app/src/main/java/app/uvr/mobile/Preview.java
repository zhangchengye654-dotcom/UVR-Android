package app.uvr.mobile;

import android.content.*;
import android.media.*;
import android.net.Uri;
import android.widget.Toast;

final class Preview {
    final Context ctx;
    final Runnable redraw;
    final AudioManager manager;
    final AudioAttributes attributes=new AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).setUsage(AudioAttributes.USAGE_MEDIA).build();
    final AudioFocusRequest focus;
    private final BroadcastReceiver unplugged=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent) { pause(); }
    };
    private MediaPlayer player;
    private boolean prepared, playing, registered;
    private int position;
    private Uri active;
    Preview(Context context,Runnable redraw) {
        ctx=context;
        this.redraw=redraw;
        manager=ctx.getSystemService(AudioManager.class);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(change->{ if (change<0) pause(); }).build();
    }
    int position() {
        if (prepared && playing) position=player.getCurrentPosition();
        return position;
    }
    void seek(int millis) {
        position=millis;
        if (prepared) player.seekTo(position,MediaPlayer.SEEK_CLOSEST);
    }
    boolean isActive(Uri uri) {
        return uri.equals(active) && (playing || !prepared);
    }
    void toggle(Uri uri) {
        if (uri.equals(active)) {
            if (!prepared) { release(false); redraw.run(); }
            else if (playing) pause();
            else start();
            return;
        }
        release(false);
        active=uri;
        player=new MediaPlayer();
        try {
            player.setAudioAttributes(attributes);
            player.setOnErrorListener((p,what,extra)->{ if (p==player) error(); return true; });
            player.setOnPreparedListener(p->{
                if (p!=player) return;
                prepared=true;
                if (position>=p.getDuration()) position=0;
                if (position>0) p.seekTo(position,MediaPlayer.SEEK_CLOSEST);
                start();
            });
            player.setOnCompletionListener(p->{
                if (p==player) { release(true); redraw.run(); }
            });
            player.setDataSource(ctx,uri);
            player.prepareAsync();
            redraw.run();
        } catch (Exception e) { error(); }
    }
    float speed=1f,pitch=1f;
    boolean loop;
    void effects(float rate,int key,boolean repeat) {
        speed=rate;pitch=(float)Math.pow(2,key/12.0);loop=repeat;
        if(playing) apply();
    }
    private void apply(){
        try {
            player.setLooping(loop);
            player.setPlaybackParams(new PlaybackParams().setPitch(pitch).setSpeed(speed));
        }catch(RuntimeException ex){Toast.makeText(ctx,"当前设备不支持此播放设置",Toast.LENGTH_SHORT).show();}
    }
    private void start() {
        if (manager.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            Toast.makeText(ctx,"暂时无法播放，请稍后重试",Toast.LENGTH_SHORT).show();
            release(false);
        } else {
            if (!registered) {
                IntentFilter f=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
                if (android.os.Build.VERSION.SDK_INT>=33)
                    ctx.registerReceiver(unplugged,f,Context.RECEIVER_NOT_EXPORTED);
                else ctx.registerReceiver(unplugged,f);
                registered=true;
            }
            player.start();apply();
            playing=true;
        }
        redraw.run();
    }
    void pause() {
        if (playing) {
            position();
            player.pause();
            playing=false;
            abandon();
            redraw.run();
        }
    }
    private void abandon() {
        manager.abandonAudioFocusRequest(focus);
        if (registered) { ctx.unregisterReceiver(unplugged); registered=false; }
    }
    void release(boolean rewind) {
        if (player!=null) {
            if (!rewind && prepared && playing) position();
            player.release();
            player=null;
            abandon();
        }
        if (rewind) position=0;
        prepared=playing=false;
        active=null;
    }
    private void error() {
        release(true);
        redraw.run();
        Toast.makeText(ctx,"无法试听，请检查文件是否已移动或删除",Toast.LENGTH_LONG).show();
    }
}
