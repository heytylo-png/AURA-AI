package com.starai.motionlab;

/** Pure Java independent face + gesture clocks. Seconds throughout. */
final class Transport {
    static final double END=5.8, GRIP=2.32;
    enum Mode { IDLE, PLAYING, HELD, PAUSED, FINISHED }
    Mode mode=Mode.IDLE;
    double time, speed=1, faceTime, speechTime, blinkStart=-100, nextBlink=1.7;
    boolean hold, loop, consumed, autoBlink=true, script, coordinated;
    double releaseEaseTime=.24;
    int blinkIndex=0, manualMouth=0;
    static double clamp(double t,double low,double high){return Math.max(low,Math.min(high,t));}
    void toggle(){
        switch(mode){
            case IDLE: case FINISHED: time=0; consumed=false; releaseEaseTime=.24; mode=Mode.PLAYING; break;
            case PLAYING: mode=Mode.PAUSED; break;
            case HELD: release(); break;
            case PAUSED: mode=Mode.PLAYING; break;
        }
    }
    void reset(){ time=0; consumed=false; releaseEaseTime=.24; mode=Mode.IDLE; }
    void release(){ if(mode==Mode.HELD){consumed=true;releaseEaseTime=coordinated?0:.24;mode=Mode.PLAYING;} }
    void setHold(boolean b){hold=b;if(!b)release();}
    void seek(double t){time=clamp(t,0,END);consumed=time>=GRIP;releaseEaseTime=.24;mode=Mode.PAUSED;}
    void blink(){blinkStart=faceTime;double[] cadence={3.1,4.0,3.55,4.4};nextBlink=faceTime+cadence[blinkIndex++%4];}
    void setMouth(int item){script=item==1;manualMouth=item==0?0:item-1;speechTime=0;}
    int eye(){double d=faceTime-blinkStart;return d<0||d>=.18?0:(d<.05||d>.13?1:2);}
    void tick(double dt){
        dt=clamp(dt,0,.1);faceTime+=dt;if(script)speechTime+=dt;
        if(autoBlink&&faceTime>=nextBlink)blink();
        if(mode!=Mode.PLAYING)return;
        // Integrate the zero-to-normal release speed over a 240ms real-time ramp.
        // The face clock above is never slowed by this gesture envelope.
        double advance=dt;
        if(coordinated&&releaseEaseTime<.24){
            double start=releaseEaseTime/.24,end=Math.min(1,(releaseEaseTime+dt)/.24);
            advance=.24*(rampIntegral(end)-rampIntegral(start))+Math.max(0,releaseEaseTime+dt-.24);
            releaseEaseTime=Math.min(.24,releaseEaseTime+dt);
        }
        double next=time+advance*speed;
        if(hold&&!consumed&&next>=GRIP){time=GRIP;consumed=true;mode=Mode.HELD;return;}
        if(next>=END){if(loop){time=next%END;consumed=false;}else{time=END;mode=Mode.FINISHED;}}else time=next;
    }
    static double rampIntegral(double x){return x*x*x*(1-.5*x);}
    void suspend(){if(mode==Mode.PLAYING)mode=Mode.PAUSED;}
}
