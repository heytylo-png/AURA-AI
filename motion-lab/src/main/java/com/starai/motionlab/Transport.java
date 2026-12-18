package com.starai.motionlab;

/** Pure Java independent face + gesture clocks. Seconds throughout. */
final class Transport {
    static final double END=5.8, GRIP=2.32;
    enum Mode { IDLE, PLAYING, HELD, PAUSED, FINISHED }
    Mode mode=Mode.IDLE;
    double time, speed=1, faceTime, speechTime, blinkStart=-100, nextBlink=1.7;
    boolean hold, loop, consumed, autoBlink=true, script;
    int blinkIndex=0, manualMouth=0;
    static double clamp(double t,double low,double high){return Math.max(low,Math.min(high,t));}
    void toggle(){
        switch(mode){
            case IDLE: case FINISHED: time=0; consumed=false; mode=Mode.PLAYING; break;
            case PLAYING: mode=Mode.PAUSED; break;
            case HELD: release(); break;
            case PAUSED: mode=Mode.PLAYING; break;
        }
    }
    void reset(){ time=0; consumed=false; mode=Mode.IDLE; }
    void release(){ if(mode==Mode.HELD){consumed=true;mode=Mode.PLAYING;} }
    void setHold(boolean b){hold=b;if(!b)release();}
    void seek(double t){time=clamp(t,0,END);consumed=time>=GRIP;mode=Mode.PAUSED;}
    void blink(){blinkStart=faceTime;double[] cadence={3.1,4.0,3.55,4.4};nextBlink=faceTime+cadence[blinkIndex++%4];}
    void setMouth(int item){script=item==1;manualMouth=item==0?0:item-1;speechTime=0;}
    int eye(){double d=faceTime-blinkStart;return d<0||d>=.18?0:(d<.05||d>.13?1:2);}
    void tick(double dt){
        dt=clamp(dt,0,.1);faceTime+=dt;if(script)speechTime+=dt;
        if(autoBlink&&faceTime>=nextBlink)blink();
        if(mode!=Mode.PLAYING)return;
        double next=time+dt*speed;
        if(hold&&!consumed&&next>=GRIP){time=GRIP;consumed=true;mode=Mode.HELD;return;}
        if(next>=END){if(loop){time=next%END;consumed=false;}else{time=END;mode=Mode.FINISHED;}}else time=next;
    }
    void suspend(){if(mode==Mode.PLAYING)mode=Mode.PAUSED;}
}
