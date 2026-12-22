package com.starai.motionlab;
import java.io.*;
import java.util.Arrays;

public final class Motion48Test {
    // Bounds from the pinned V4.7.1 art pack; no extra art is used.
    static final float[] P={0.0f,0.0125f,0.025f,0.0375f,0.05f,0.0625f,0.075f,0.0875f,0.1f,0.1125f,0.125f,0.1375f,0.15f,0.1625f,0.175f,0.1875f,0.2f,0.2125f,0.225f,0.2375f,0.25f,0.2625f,0.275f,0.2875f,0.3f,0.3125f,0.325f,0.33f,0.3375f,0.35f,0.3625f,0.375f,0.3875f,0.4f,0.4125f,0.425f,0.4375f,0.45f,0.4625f,0.47f,0.475f,0.4875f,0.5f,0.5125f,0.525f,0.5375f,0.55f,0.5625f,0.575f,0.5875f,0.6f,0.6125f,0.625f,0.6375f,0.65f,0.6625f,0.675f,0.6875f,0.69f,0.7f,0.7125f,0.725f,0.7375f,0.75f,0.7625f,0.775f,0.7875f,0.8f,0.8125f,0.825f,0.8375f,0.85f,0.8625f,0.875f,0.8875f,0.9f,0.91f,0.9125f,0.925f,0.9375f,0.95f,0.9625f,0.975f,0.9875f,1.0f};
    static final int[][] BOX={
        {163,482,281,863},
        {163,482,282,860},
        {164,481,282,858},
        {165,481,282,854},
        {166,481,282,851},
        {168,481,281,848},
        {171,481,279,844},
        {174,483,274,834},
        {175,482,275,823},
        {176,482,275,814},
        {178,482,327,810},
        {181,482,329,806},
        {184,482,297,801},
        {186,482,310,797},
        {188,482,326,793},
        {189,482,332,788},
        {189,482,342,784},
        {189,482,351,779},
        {187,482,361,772},
        {186,482,369,763},
        {183,482,378,754},
        {179,482,386,750},
        {172,482,399,778},
        {166,482,412,769},
        {164,482,415,757},
        {166,486,410,736},
        {165,486,411,730},
        {165,486,411,726},
        {165,486,412,722},
        {165,486,413,716},
        {165,486,414,711},
        {165,486,416,706},
        {167,486,412,699},
        {169,486,413,693},
        {173,486,411,685},
        {168,485,420,684},
        {164,485,425,678},
        {160,485,431,670},
        {154,481,442,673},
        {154,481,442,668},
        {154,481,443,665},
        {154,481,445,656},
        {154,481,448,648},
        {155,481,451,643},
        {156,481,455,637},
        {156,481,461,631},
        {157,481,466,623},
        {162,482,464,585},
        {164,482,463,569},
        {169,486,451,543},
        {169,486,452,527},
        {162,486,474,518},
        {166,486,471,507},
        {166,486,472,496},
        {164,486,477,487},
        {165,486,479,484},
        {166,486,480,484},
        {166,486,480,485},
        {166,486,480,485},
        {166,486,478,485},
        {165,486,478,484},
        {165,486,476,484},
        {165,486,475,483},
        {164,486,473,482},
        {163,486,472,482},
        {163,486,470,483},
        {165,486,466,478},
        {164,486,465,480},
        {163,486,465,481},
        {160,486,466,490},
        {159,486,466,488},
        {158,486,466,487},
        {157,486,466,486},
        {156,486,465,485},
        {156,486,462,484},
        {155,486,461,483},
        {155,486,461,483},
        {155,486,458,483},
        {154,486,455,483},
        {154,486,450,482},
        {156,486,445,478},
        {156,486,441,476},
        {152,486,442,478},
        {152,486,438,476},
        {152,486,437,475},
    };
    static void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    static float cross(float[] xy,int a,int b,int c){
        return (xy[b*2]-xy[a*2])*(xy[c*2+1]-xy[a*2+1])-(xy[c*2]-xy[a*2])*(xy[b*2+1]-xy[a*2+1]);
    }
    static float[] grid(Motion48 m,int idx,short[] flow,float mix){
        int[] box=BOX[idx];float[] xy=new float[ArmFlow.COORDS];
        int k=0;
        for(int j=0;j<=ArmFlow.H;j++)for(int i=0;i<=ArmFlow.W;i++,k++){
            float x=box[0]+i*(box[2]/(float)ArmFlow.W)+flow[k*2]*mix/64f;
            float y=box[1]+j*(box[3]/(float)ArmFlow.H)+flow[k*2+1]*mix/64f;
            m.mapArm(x,y,xy,k*2);
            check(Float.isFinite(xy[k*2])&&Float.isFinite(xy[k*2+1]),"finite local map");
            float distance=(float)Math.hypot(xy[k*2]-x,xy[k*2+1]-y);
            check(distance<22,"bounded local displacement");
            if(mix==0 && idx==0)check(distance==0,"rest exact");
        }
        int stride=ArmFlow.W+1;
        for(int j=0;j<ArmFlow.H;j++)for(int i=0;i<ArmFlow.W;i++){
            k=j*stride+i;
            check(cross(xy,k,k+1,k+stride)>0&&cross(xy,k+1,k+stride+1,k+stride)>0,"local mesh must not fold at "+idx);
        }
        return xy;
    }
    public static void main(String[] args)throws Exception{
        ArmFlow flow=new ArmFlow(new FileInputStream(args[0]),85);
        check(P.length==Motion48Anchors.XY.length,"landmark count");
        Motion48 m=new Motion48();
        float[] s=new float[20],out=new float[2];
        for(float p:new float[]{0,.69f,.8f,1}){
            Arrays.fill(s,0);s[0]=p;s[15]=3;s[16]=7;s[17]=-1;
            float[] raw=s.clone();m.reset(p);m.update(s,0,0,1./60,Transport.Mode.PLAYING);
            check(Arrays.equals(s,raw),"rest/contact state exact");
            m.mapArm(450,850,out,0);check(out[0]==450&&out[1]==850&&m.bagSway==0,"rest/contact local map exact");
        }
        for(double step:new double[]{1./90,1./60,1./30,.1})for(int dir:new int[]{1,-1}){
            m.reset(dir==1?0:1);
            for(int ii=0;ii<84;ii++){
                int i=dir==1?ii:83-ii;
                for(float phase:new float[]{.25f,.5f,.75f,1f}){
                    float blend=dir==1?phase:1-phase;
                    Arrays.fill(s,0);s[0]=Motion48.lerp(P[i],P[i+1],blend);
                    s[15]=4;s[16]=5;s[17]=2;
                    m.update(s,i,blend,step,Transport.Mode.PLAYING);
                    check(s[15]==4&&s[16]==5&&s[17]==2,"bag root and roll unchanged");
                    check(Math.abs(s[4])<=.95f,"shoulder bound");
                    check(Math.abs(m.bagSway)<=2.8f,"bag bound");
                    check(Motion48.bagOffset(345,960,1,m.bagSway)==0,"upper strap locked");
                    grid(m,i,flow.forward[i],blend);grid(m,i+1,flow.backward[i],1-blend);
                }
            }
        }
        Transport t=new Transport();t.coordinated=true;t.setHold(true);t.setMouth(1);t.speed=.5;t.toggle();
        while(t.mode!=Transport.Mode.HELD)t.tick(1./60);
        double old=t.speechTime;t.blink();t.tick(.065);
        check(t.eye()==2&&t.time==Transport.GRIP&&t.speechTime>old,"blink/speech independent on held gesture");
        t.release();t.tick(.05);check(t.time>Transport.GRIP,"release");
        System.out.println("PASS V4.8 contact/rest exact, positive repaired mesh cells both directions, bounded secondary motion, independent face.");
    }
}
