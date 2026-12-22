package com.starai.motionlab;

/** Adds a small whole-body counterweight and free-arm response over V4.8.
 * A shared torso map keeps the active hand/strap registered. The extra shared
 * displacement is zero throughout contact; the opposite arm has its own lag.
 * No new images, bones or texture resampling are baked into the asset pack. */
final class Motion49 {
    private float previous,quick,late,headLag,armAngle;
    private float armC=1,armS;
    float hips;
    private boolean initialized;
    static float clip(float x,float limit){return Math.max(-limit,Math.min(limit,x));}
    static float pulse(double t,double a,double b,double c,double d){
        return (float)CoordinatedMotion.pulse(t,a,b,c,d);
    }
    static float contactGate(float p){return 1-MeshMath.ss((p-.47f)/.22f);}
    void reset(float p){
        previous=p;quick=late=headLag=armAngle=hips=armS=0;armC=1;initialized=true;
    }
    void update(float[] s,double t,double dt,Transport.Mode mode){
        float p=s[0];
        if(!initialized)reset(p);
        dt=Math.max(0,Math.min(.1,dt));
        if(mode==Transport.Mode.PAUSED||mode==Transport.Mode.IDLE||mode==Transport.Mode.FINISHED){
            reset(p);return;
        }
        boolean moving=mode==Transport.Mode.PLAYING;
        float v=moving&&dt>0?clip((p-previous)/(float)dt,1.6f):0;
        previous=p;
        quick+=(v-quick)*(float)(1-Math.exp(-dt*12));
        late+=(v-late)*(float)(1-Math.exp(-dt*3.9));
        headLag+=(late-headLag)*(float)(1-Math.exp(-dt*6.1));
        float lead=quick-late;
        float envelope=moving?pulse(t,.10,.42,5.20,5.68):1;
        float prep=moving?pulse(t,.13,.40,.64,1.20):0;
        float unwind=moving?pulse(t,2.92,3.18,3.62,4.30):0;
        float settle=moving?pulse(t,4.58,4.98,5.18,5.58):0;
        // Counterweight begins before the lifting hand, then unwinds before
        // the hand reaches its authored resting position. At contact, keep
        // V4.8's exact original torso, active arm, strap and bag controls.
        float gate=envelope*contactGate(p);
        float drive=clip(.82f*prep+.84f*p+.32f*quick-.48f*unwind-.36f*settle,1);
        if(gate!=0){
            s[1]-=.95f*drive*gate;
            s[2]-=5.0f*drive*gate;
            s[3]+=1.8f*drive*gate;
            s[4]+=2.6f*drive*gate;
            hips=5.0f*drive*gate;
        }else hips=0;
        // Head rotation responds oppositely and slightly later, while the
        // face sprites use exactly the same head affine as the body.
        if(envelope!=0){
            s[5]+=envelope*clip(.68f*drive+.37f*headLag,.95f);
            s[6]+=envelope*clip(.60f*lead-.35f*headLag,.8f);
            // Distinct time constants, not identical sine waves or cloned motion.
            s[8]=clip(s[8]+envelope*1.9f*(late-headLag),11);
            s[9]=clip(s[9]+envelope*1.15f*lead,5.5f);
            s[10]=clip(s[10]-envelope*.8f*(quick-headLag),5.5f);
            s[11]=clip(s[11]+envelope*.9f*lead,9);
            s[12]=clip(s[12]-envelope*.7f*(late-headLag),9);
            s[13]=clip(s[13]+envelope*.85f*headLag,6);
            s[14]=clip(s[14]-envelope*.55f*late,6);
        }
        // Passive-arm motion relaxes during a held grip rather than following
        // the exact active arm phase. A long lever makes 1.25 degrees visible.
        float target=clip(-.82f*p-.44f*late-.58f*lead+.30f*unwind+.16f*settle,1.25f);
        armAngle+=(target-armAngle)*(float)(1-Math.exp(-dt*6.7));
        float visible=armAngle*envelope;
        armC=(float)Math.cos(MeshMath.radians(visible));
        armS=(float)Math.sin(MeshMath.radians(visible));
    }
    /** Soft inner boundary of the passive sleeve/hand, traced against the
     * original 1024x1536 body. Distal hand stays essentially rigid while the
     * join blends into the cardigan. The skirt edge is still a baked overlap. */
    static float inner(float y){
        if(y<900)return 692;
        if(y<1020)return 692+62*MeshMath.ss((y-900)/120);
        if(y<1150)return 754+36*MeshMath.ss((y-1020)/130);
        if(y<1280)return 790+5*MeshMath.ss((y-1150)/130);
        return 795-20*MeshMath.ss((y-1280)/65);
    }
    void apply(float x,float y,boolean body,float[] out,int o){
        // Same mapping on body and moving arm at a given native coordinate.
        // Lower legs/frame border, head and upper strap are not affected.
        if(hips!=0&&y>760&&y<1440)out[o]+=hips*MeshMath.win(y,760,1000,1135,1440);
        // The opposite arm exists only in the body texture. Do not transform
        // vertices of the separately composited reaching arm.
        if(body&&y>500&&x>680&&y<1440&&armS!=0){
            float w=MeshMath.ss((x-inner(y))/43)*MeshMath.ss((y-500)/160)
                *(1-MeshMath.ss((y-1335)/105));
            float dx=x-735,dy=y-520;
            out[o]+=((armC-1)*dx-armS*dy)*w;
            out[o+1]+=(armS*dx+(armC-1)*dy)*w;
        }
    }
}
