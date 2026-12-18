package com.starai.motionlab;

/** Small, bounded ambient channels and damped tracking of the approved accessory controls.
 * Time is actual foreground display time; no clock advances while suspended. */
final class LiveMotion {
    private final float[] position=new float[12],velocity=new float[12],goal=new float[12];
    private boolean initialized;
    private double elapsed;
    private float ambient,headFollow,headVelocity;
    private static final float[] LIMIT={11,5.5f,5.5f,9,9,6,6,12,13,3.6f,5,4};
    private static final float[] FREQ={4.1f,5.1f,5.4f,6f,6.3f,4.8f,5.1f,4.0f,4.2f,4.2f,4.5f,4.8f};
    private static final float PI=(float)Math.PI;
    void reset(float[] s){for(int i=0;i<12;i++){position[i]=s[8+i];velocity[i]=0;}ambient=0;headFollow=headVelocity=0;elapsed=0;initialized=true;}
    static float sin(double x){return (float)Math.sin(x);}
    static float clip(float x,float lim){return Math.max(-lim,Math.min(lim,x));}
    void apply(float[] s,double dt,Transport.Mode mode,double speed){
        if(!initialized)reset(s);
        // Pause/scrub deliberately shows the selected raw body pose for inspection.
        if(mode==Transport.Mode.PAUSED){reset(s);return;}
        dt=Math.max(0,Math.min(.10,dt));elapsed+=dt;
        boolean moving=mode==Transport.Mode.PLAYING,held=mode==Transport.Mode.HELD;
        float quiet=moving?.30f:1f;
        ambient+=(quiet-ambient)*(float)(1-Math.exp(-dt*4.5));
        double b=2*Math.PI*elapsed/4.6,drift=2*Math.PI*elapsed/8.9;
        float breath=ambient*(1.55f*sin(b)+.20f*sin(2*b+.5));
        s[7]+=breath;
        s[2]+=ambient*.95f*sin(drift);
        s[5]+=ambient*.24f*sin(drift+.45);
        s[6]+=ambient*.42f*sin(b-.64);
        // Gesture speed drives a bounded follow-through in the head (no face seam).
        float headGoal=moving?clip(s[1]*(float)(speed-1)*-.13f,.32f):0;
        for(int i=0;i<12;i++){
            // Bag translation/roll settle toward the contact pose; free accessories settle
            // out of their baked inertial offset rather than freezing at the held sample.
            float g=s[8+i];
            if(!moving&&!(held&&i>=7&&i<=9))g=0;
            if(moving&&!(i>=7&&i<=9))g*=Math.max(.65f,Math.min(1.35f,(float)speed));
            goal[i]=g;
        }
        goal[0]+=ambient*1.05f*sin(drift+.3);
        goal[1]+=ambient*.48f*sin(b-.3);
        goal[2]+=ambient*.42f*sin(b+.5);
        goal[3]+=ambient*.44f*sin(b-.45);
        goal[4]+=ambient*.40f*sin(b+.38);
        goal[5]+=ambient*.42f*sin(b-.6);
        goal[6]+=ambient*.34f*sin(b-.15);
        goal[10]+=ambient*.57f*sin(drift-.9);
        goal[11]+=ambient*.50f*sin(drift-.6);
        int steps=Math.max(1,(int)Math.ceil(dt*240));float h=(float)(dt/steps);
        for(int step=0;step<steps;step++){
            float w=2*PI*3.2f;
            headVelocity+=(w*w*(headGoal-headFollow)-2*.87f*w*headVelocity)*h;
            headFollow=clip(headFollow+headVelocity*h,.38f);
            for(int i=0;i<12;i++){
                w=2*PI*FREQ[i];float target=clip(goal[i],LIMIT[i]);
                velocity[i]+=(w*w*(target-position[i])-2*.82f*w*velocity[i])*h;
                float next=position[i]+velocity[i]*h;
                position[i]=clip(next,LIMIT[i]);if(next!=position[i])velocity[i]=0;
            }
        }
        s[5]+=headFollow;
        for(int i=0;i<12;i++)s[8+i]=position[i];
    }
}
