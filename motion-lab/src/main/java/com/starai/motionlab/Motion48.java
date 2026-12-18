package com.starai.motionlab;

/** V4.8 experimental local follow-through. The approved arm textures, progress,
 * hold timing and upper strap are unchanged. All local corrections are exactly
 * zero at rest and before hand contact. Both interpolating meshes share this map. */
final class Motion48 {
    private float previous,fast,slow;
    private float wristX,wristY,axisX,axisY,palmLength,elbowX,elbowY,sleeveRadius;
    private float angle,rotC=1,rotS,curl,sleeve;
    float bagSway;
    private boolean initialized;
    static float clamp(float x,float lim){return Math.max(-lim,Math.min(lim,x));}
    static float gate(float p){
        return MeshMath.ss((p-.025f)/.12f)*(1-MeshMath.ss((p-.57f)/.12f));
    }
    void reset(float p){previous=p;fast=slow=0;initialized=true;angle=curl=sleeve=bagSway=0;rotC=1;rotS=0;}
    void update(float[] s,int lo,float mix,double dt,Transport.Mode mode){
        float p=s[0];
        if(!initialized)reset(p);
        dt=Math.max(0,Math.min(.1,dt));
        boolean moving=mode==Transport.Mode.PLAYING;
        // Do not transfer stale velocity across loop, seek, pause, or hold.
        float v=moving&&dt>0?clamp((p-previous)/(float)dt,1.7f):0;
        previous=p;
        if(!moving){fast=slow=0;}
        else{
            fast+=(v-fast)*(float)(1-Math.exp(-dt*15));
            slow+=(v-slow)*(float)(1-Math.exp(-dt*5));
        }
        float e=gate(p),lag=fast-slow;
        if(mode==Transport.Mode.HELD||mode==Transport.Mode.IDLE||mode==Transport.Mode.FINISHED)e=0;
        // A small wrist lead/drag, plus a local distal flex. These are not new
        // anatomical finger poses; the painted keyforms still do the main work.
        angle=e*clamp(-2.6f*fast-1.2f*lag,4.0f);
        curl=e*clamp(2.0f+2.4f*fast,4.0f);
        sleeve=e*clamp(3.7f*lag,3f);
        bagSway=e*clamp(-3.2f*slow,2.8f);
        rotC=(float)Math.cos(MeshMath.radians(angle));
        rotS=(float)Math.sin(MeshMath.radians(angle));
        // These channels are shared by body and arm, never contact parameters.
        if(e!=0){
            s[4]+=e*clamp(-.95f*fast,.95f);
            s[18]=clamp(s[18]+e*2.0f*lag,5);
            s[19]=clamp(s[19]+e*1.5f*lag,4);
        }
        float[] a=Motion48Anchors.XY[lo],b=Motion48Anchors.XY[lo+1];
        elbowX=lerp(a[0],b[0],mix);elbowY=lerp(a[1],b[1],mix);
        float cuffX=lerp(a[2],b[2],mix),cuffY=lerp(a[3],b[3],mix);
        wristX=lerp(a[4],b[4],mix);wristY=lerp(a[5],b[5],mix);
        float dx=lerp(a[6],b[6],mix)-wristX,dy=lerp(a[7],b[7],mix)-wristY;
        palmLength=(float)Math.hypot(dx,dy);axisX=dx/Math.max(1,palmLength);axisY=dy/Math.max(1,palmLength);
        sleeveRadius=Math.min(105f,.72f*(float)Math.hypot(cuffX-elbowX,cuffY-elbowY));
    }
    static float lerp(float a,float b,float t){return a+(b-a)*t;}
    void mapArm(float x,float y,float[] out,int i){
        // Compact, smooth elbow fabric response, pinned at shoulder and cuff.
        if(sleeve!=0){
            float ex=x-elbowX,ey=y-elbowY,q=(ex*ex+ey*ey)/(sleeveRadius*sleeveRadius);
            if(q<1){
                float w=(1-q)*(1-q)*MeshMath.ss((y-650)/90);
                x+=axisY*sleeve*w;y-=axisX*sleeve*w;
            }
        }
        if(angle!=0||curl!=0){
            float dx=x-wristX,dy=y-wristY;
            float u=dx*axisX+dy*axisY,v=-dx*axisY+dy*axisX;
            if(u>0&&u<300&&Math.abs(v)<122){
                float w=MeshMath.ss(u/45)*(1-MeshMath.ss((Math.abs(v)-85)/37))*(1-MeshMath.ss((u-240)/60));
                float bend=MeshMath.ss((u-palmLength*.85f)/66)*w;
                // Distal fingers flex progressively; a cross-hand gradient makes
                // the response less like a rigid mitten. No flex at the wrist.
                float f=curl*bend*(.7f+.3f*MeshMath.ss((v+55)/110));
                x+=((rotC-1)*dx-rotS*dy)*w-axisY*f;
                y+=(rotS*dx+(rotC-1)*dy)*w+axisX*f;
            }
        }
        out[i]=x;out[i+1]=y;
    }
    static float bagOffset(float x,float y,float bw,float sway){
        // Free lower bag motion fades to zero well beneath the upper strap.
        return sway*bw*MeshMath.win(y,1030,1135,1265,1345)*MeshMath.win(x,95,145,330,390);
    }
}
