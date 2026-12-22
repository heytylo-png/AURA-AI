package com.starai.motionlab;

/** V4.7: authored motion remains the source of truth. Add bounded, time-based
 * coordination to the existing mesh; never change pose progress or grip geometry. */
final class CoordinatedMotion {
    private final float[] spring=new float[5],velocity=new float[5],goal=new float[5];
    private float previousProgress,filteredSpeed,fast,slow;
    private boolean initialized;
    private static final float[] LIMIT={.68f,2.8f,2.8f,1.3f,.48f};
    private static final float[] FREQ={2.2f,2.4f,3.0f,2.5f,2.0f};
    static float clamp(float x,float limit){return Math.max(-limit,Math.min(limit,x));}
    static double smooth(double x){x=Math.max(0,Math.min(1,x));return x*x*(3-2*x);}
    static double pulse(double t,double a,double b,double c,double d){return smooth((t-a)/(b-a))*(1-smooth((t-c)/(d-c)));}
    // Monotone, endpoint/slope-preserving timing changes only in reach/return.
    static double tempo(double t){
        double a,b;
        if(t>=.55&&t<=Transport.GRIP){a=.55;b=Transport.GRIP;}
        else if(t>=3.0&&t<=5.12){a=3.0;b=5.12;}
        else return t;
        double u=(t-a)/(b-a),s=Math.sin(Math.PI*u);
        return a+(b-a)*(u-.085*Math.sin(2*Math.PI*u)*s*s);
    }
    void reset(float progress){
        previousProgress=progress;filteredSpeed=fast=slow=0;initialized=true;
        for(int i=0;i<5;i++){spring[i]=velocity[i]=goal[i]=0;}
    }
    void apply(float[] s,double time,double dt,Transport.Mode mode){
        if(!initialized)reset(s[0]);
        dt=Math.max(0,Math.min(.1,dt));
        if(mode==Transport.Mode.PAUSED){reset(s[0]);return;}
        boolean held=mode==Transport.Mode.HELD;
        boolean moving=mode==Transport.Mode.PLAYING;
        float v=dt>0&&moving?clamp((s[0]-previousProgress)/(float)dt,1.6f):0;
        previousProgress=s[0];
        float h=(float)dt;
        filteredSpeed+=(v-filteredSpeed)*(float)(1-Math.exp(-h*14));
        fast+=(filteredSpeed-fast)*(float)(1-Math.exp(-h*11));
        slow+=(filteredSpeed-slow)*(float)(1-Math.exp(-h*4.5));
        float lag=fast-slow;
        // Preparation leads the moving wrist; the return shifts the active shoulder
        // back just before the arm drops. No independent arm/strap displacement.
        float prep=moving?(float)pulse(time,.18,.42,.64,1.16):0;
        float unwind=moving?(float)pulse(time,2.90,3.13,3.45,4.22):0;
        float settle=moving?(float)pulse(time,4.66,5.02,5.19,5.68):0;
        float engage=moving||held?s[0]:0;
        goal[0]=-.38f*prep+.36f*engage-.32f*unwind+.18f*settle+.23f*fast;
        goal[1]=-1.65f*prep+1.45f*engage-1.6f*unwind+1.3f*fast;
        goal[2]=-1.65f*prep+1.7f*fast-1.5f*unwind-(held?.9f:0);
        goal[3]=.4f*engage+.7f*fast-.4f*settle;
        goal[4]=.25f*prep-.2f*engage-.32f*slow+.18f*unwind;
        int steps=Math.max(1,(int)Math.ceil(dt*240));h=(float)(dt/steps);
        for(int j=0;j<steps;j++)for(int i=0;i<5;i++){
            float w=6.2831853f*FREQ[i],target=clamp(goal[i],LIMIT[i]);
            velocity[i]+=(w*w*(target-spring[i])-2*.92f*w*velocity[i])*h;
            float next=spring[i]+velocity[i]*h;
            spring[i]=clamp(next,LIMIT[i]);if(next!=spring[i])velocity[i]=0;
        }
        s[1]+=spring[0];s[2]+=spring[1];s[4]+=spring[2];s[3]+=spring[3];s[5]+=spring[4];
        // Delayed, bounded response at separate time constants. Grip translation and
        // roll are deliberately untouched; only the free tassels can follow through.
        s[8]=clamp(s[8]+2.4f*lag,11);
        s[9]=clamp(s[9]+1.5f*lag,5.5f);
        s[10]=clamp(s[10]+1.1f*lag,5.5f);
        s[11]=clamp(s[11]-2.5f*(filteredSpeed-fast),9);
        s[12]=clamp(s[12]-2.1f*(filteredSpeed-fast),9);
        s[13]=clamp(s[13]+1.6f*lag,6);
        s[14]=clamp(s[14]+1.3f*lag,6);
        s[18]=clamp(s[18]-2.8f*lag,5);
        s[19]=clamp(s[19]-2.1f*lag,4);
    }
}
