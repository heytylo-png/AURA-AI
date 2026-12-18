package com.starai.motionlab;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import java.util.concurrent.*;

public final class MotionActivity extends Activity {
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    MotionView motion; Button play,release,reset,blink; TextView status,metrics; SeekBar timeline,speed;
    CheckBox hold,loop,auto,smooth; Spinner mouth;
    boolean destroyed,updating,resumed;
    static final String[] MOUTH_LABELS={"Rest","Scripted speech (silent)","Closed","Wide","Open","Round","Mid","Consonant","F / V"};
    int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    LinearLayout row(){LinearLayout r=new LinearLayout(this);r.setOrientation(LinearLayout.HORIZONTAL);r.setGravity(Gravity.CENTER_VERTICAL);return r;}
    TextView text(String t,int sp){TextView v=new TextView(this);v.setText(t);v.setTextSize(sp);v.setTextColor(0xffeeeae4);return v;}
    Button button(String t,Runnable f){Button b=new Button(this);b.setText(t);b.setAllCaps(false);b.setOnClickListener(v->{f.run();refresh();motion.invalidate();});return b;}
    void equal(LinearLayout r,View v){r.addView(v,new LinearLayout.LayoutParams(0,dp(48),1));}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(0xff17191f);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            // System bars are always kept outside controls, including target-SDK edge-to-edge.
            v.setPadding(insets.getSystemWindowInsetLeft()+dp(10),insets.getSystemWindowInsetTop()+dp(6),insets.getSystemWindowInsetRight()+dp(10),insets.getSystemWindowInsetBottom()+dp(6));return insets;
        });
        root.addView(text("Starai · Motion Lab 4.7.1",20));
        status=text("Loading native-resolution assets…",13);root.addView(status);
        motion=new MotionView(this);root.addView(motion,new LinearLayout.LayoutParams(-1,0,1));
        metrics=text("Canvas diagnostics will appear here",12);root.addView(metrics);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(false);
        LinearLayout controls=new LinearLayout(this);controls.setOrientation(LinearLayout.VERTICAL);scroll.addView(controls);
        LinearLayout actions=row();
        play=button("Play",()->motion.control.toggle());release=button("Release",()->motion.control.release());reset=button("Reset",()->motion.resetGesture());
        equal(actions,play);equal(actions,release);equal(actions,reset);controls.addView(actions);
        LinearLayout toggles=row();
        hold=new CheckBox(this);hold.setText("Hold at grip");hold.setOnCheckedChangeListener((v,b)->{motion.control.setHold(b);refresh();});
        loop=new CheckBox(this);loop.setText("Loop");loop.setOnCheckedChangeListener((v,b)->motion.control.loop=b);
        smooth=new CheckBox(this);smooth.setText("V4.7");smooth.setChecked(true);smooth.setOnCheckedChangeListener((v,b)->{motion.setCoordinated(b);refresh();});
        equal(toggles,hold);equal(toggles,loop);equal(toggles,smooth);controls.addView(toggles);
        timeline=new SeekBar(this);timeline.setMax(5800);controls.addView(timeline);
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int p,boolean from){if(from&&!updating){motion.seek(p/1000.0);refresh();motion.invalidate();}}
        });
        LinearLayout pace=row();TextView speedLabel=text("Speed 1.00×",12);pace.addView(speedLabel);
        speed=new SeekBar(this);speed.setMax(20);speed.setProgress(10);pace.addView(speed,new LinearLayout.LayoutParams(0,-2,1));
        speed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int p,boolean user){motion.control.speed=.5+p*.05;speedLabel.setText(String.format(Locale.US,"Speed %.2f×",motion.control.speed));}
        });controls.addView(pace);
        LinearLayout face=row();auto=new CheckBox(this);auto.setText("Auto blink");auto.setChecked(true);auto.setOnCheckedChangeListener((v,b)->motion.control.autoBlink=b);
        blink=button("Blink now",()->motion.control.blink());equal(face,auto);equal(face,blink);controls.addView(face);
        mouth=new Spinner(this);ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,MOUTH_LABELS);mouth.setAdapter(adapter);
        mouth.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int pos,long id){motion.control.setMouth(pos);motion.invalidate();}});
        controls.addView(mouth,new LinearLayout.LayoutParams(-1,dp(48)));
        root.addView(scroll,new LinearLayout.LayoutParams(-1,dp(272)));
        setContentView(root);root.requestApplyInsets();setControls(false);
        motion.report=this::refresh;
        worker.submit(()->{
            try{MotionAssets assets=new MotionAssets(getAssets());runOnUiThread(()->{if(destroyed)return;motion.install(assets);motion.setActive(resumed);setControls(true);refresh();});}
            catch(Exception ex){runOnUiThread(()->{if(!destroyed)status.setText("Asset load failed: "+ex.getMessage());});}
        });
    }
    void setControls(boolean b){for(View v:new View[]{play,release,reset,blink,hold,loop,auto,smooth,mouth,timeline,speed})v.setEnabled(b);}
    void refresh(){
        if(destroyed||motion==null||motion.data==null)return;
        Transport.Mode mode=motion.control.mode;
        status.setText(String.format(Locale.US,"%s · %s · %.2f / 5.80 s · pose %d/%d",motion.control.coordinated?"4.7":"4.6",mode,motion.control.time,motion.armIndex+1,motion.data.arms.length));
        play.setText(mode==Transport.Mode.PLAYING?"Pause":mode==Transport.Mode.HELD?"Held":mode==Transport.Mode.PAUSED?"Resume":"Play");
        play.setEnabled(mode!=Transport.Mode.HELD);release.setEnabled(mode==Transport.Mode.HELD);updating=true;timeline.setProgress((int)(motion.control.time*1000));updating=false;
        metrics.setText(String.format(Locale.US,"%s Canvas · %.0f draws/s · CPU %.2f ms · wall %.2f ms (max %.2f)\nArt %.1f MiB + 1.04 MiB flow · not GPU/presentation",motion.isHardwareAccelerated()?"HW":"SW",motion.rate,motion.cpuMs,motion.wallMs,motion.peakMs,motion.data.bytes/1048576.0));
    }
    @Override public void onResume(){super.onResume();resumed=true;if(motion!=null){motion.setActive(true);refresh();}}
    @Override public void onPause(){resumed=false;if(motion!=null)motion.setActive(false);super.onPause();}
    @Override public void onDestroy(){destroyed=true;worker.shutdownNow();super.onDestroy();}
}
