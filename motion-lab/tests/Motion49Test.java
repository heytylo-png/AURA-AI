package com.starai.motionlab;
import java.io.*;
import java.util.*;

public final class Motion49Test {
    static final int BW=64,BH=96;
    static final int STRIDE=BW+1;
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static float cross(float[] a,int i,int j,int k){
        return (a[2*j]-a[2*i])*(a[2*k+1]-a[2*i+1])-(a[2*k]-a[2*i])*(a[2*j+1]-a[2*i+1]);
    }
    static float minArea(float[] a,int w,int h){
        float min=Float.POSITIVE_INFINITY;
        int stride=w+1;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int k=y*stride+x;
            min=Math.min(min,Math.min(cross(a,k,k+1,k+stride),cross(a,k+1,k+stride+1,k+stride)));
        }
        return min;
    }
    static void sample(float[][] track,double t,float[] out){
        double ix=Math.max(0,Math.min(348,t*60));int a=(int)ix,b=Math.min(348,a+1);
        for(int i=0;i<20;i++)out[i]=Motion48.lerp(track[a][i],track[b][i],(float)(ix-a));
    }
    static int lower(float p){
        int lo=0,hi=84;while(hi-lo>1){int mid=(lo+hi)/2;if(Motion48Test.P[mid]<=p)lo=mid;else hi=mid;}return lo;
    }
    static void arm(MeshMath.Map map,Motion48 local,int idx,short[] flow,float f,float[] out){
        int[] box=Motion48Test.BOX[idx];float[] q=new float[2];int k=0;
        for(int j=0;j<=ArmFlow.H;j++)for(int i=0;i<=ArmFlow.W;i++,k++){
            float x=box[0]+i*(box[2]/(float)ArmFlow.W)+flow[k*2]*f/64f;
            float y=box[1]+j*(box[3]/(float)ArmFlow.H)+flow[k*2+1]*f/64f;
            local.mapArm(x,y,q,0);map.map(q[0],q[1],0,false,out,k*2);
        }
    }
    static float dist(float x,float y,float u,float v){return (float)Math.hypot(x-u,y-v);}
    public static void main(String[] args)throws Exception{
        ArmFlow flow=new ArmFlow(new FileInputStream(args[0]),85);
        List<float[]> rows=new ArrayList<>();
        try(BufferedReader r=new BufferedReader(new FileReader(args[1]))){
            for(String s;(s=r.readLine())!=null;){String[] parts=s.split(" ");check(parts.length==20,"track size");float[] row=new float[20];for(int j=0;j<20;j++)row[j]=Float.parseFloat(parts[j]);rows.add(row);}
        }
        check(rows.size()==349,"track count");float[][] track=rows.toArray(new float[0][]);
        float[] w=new float[STRIDE*(BH+1)],oldBody=new float[2*w.length],newBody=new float[2*w.length];
        float[] oldArm=new float[ArmFlow.COORDS],newArm=new float[ArmFlow.COORDS];
        int k=0;for(int y=0;y<=BH;y++)for(int x=0;x<=BW;x++)w[k++]=MeshMath.bagWeight(x*16,y*16);
        double[][] settings={{1,1./60},{.5,1./90},{1.5,1./30},{1,.1}};
        float minBody=Float.POSITIVE_INFINITY,minArm=Float.POSITIVE_INFINITY,maxPassive=0,maxHead=0,maxHip=0;
        int checked=0;
        for(double[] setting:settings){
            Transport t=new Transport();t.coordinated=true;t.setHold(true);t.setMouth(1);t.speed=setting[0];t.loop=false;
            LiveMotion live=new LiveMotion();CoordinatedMotion coordinator=new CoordinatedMotion();Motion48 local=new Motion48();Motion49 whole=new Motion49();
            float[] base=new float[20],next=new float[20],a=new float[6],v=new float[2],ref=new float[2];int held=0,frames=0;
            t.toggle();
            // Start exactly at t=0, then complete the authored gesture including a real hold.
            while(true){
                double dt=frames==0?0:setting[1];
                sample(track,CoordinatedMotion.tempo(t.time),base);
                live.apply(base,dt,t.mode,t.speed);coordinator.apply(base,t.time,dt,t.mode);
                int lo=lower(base[0]);float mix=ArmFlow.mix(base[0],Motion48Test.P[lo],Motion48Test.P[lo+1]);
                local.update(base,lo,mix,dt,t.mode);System.arraycopy(base,0,next,0,20);
                whole.update(next,t.time,dt,t.mode);
                check(base[0]==next[0]&&base[15]==next[15]&&base[16]==next[16]&&base[17]==next[17]&&base[18]==next[18]&&base[19]==next[19],"pose and bag channels unchanged");
                if(base[0]>=.69f){for(int index:new int[]{1,2,3,4,7})check(base[index]==next[index],"contact torso exact");check(whole.hips==0,"contact hips locked");}
                MeshMath.Map old=new MeshMath.Map(base,local.bagSway),fresh=new MeshMath.Map(next,local.bagSway,whole);
                fresh.headAffine(a);fresh.map(543,350,0,false,v,0);
                check(dist(v[0],v[1],a[0]*543+a[2]*350+a[4],a[1]*543+a[3]*350+a[5])<.001f,"face affine exact");
                old.map(543,350,0,false,ref,0);maxHead=Math.max(maxHead,dist(v[0],v[1],ref[0],ref[1]));
                old.map(520,1050,0,false,ref,0);fresh.map(520,1050,0,false,v,0);maxHip=Math.max(maxHip,dist(v[0],v[1],ref[0],ref[1]));
                old.map(858,1260,0,true,ref,0);fresh.map(858,1260,0,true,v,0);maxPassive=Math.max(maxPassive,dist(v[0],v[1],ref[0],ref[1]));
                if(base[0]>=.69f){
                    // Sample actual active-hand/strap region and verify identical mapped points.
                    for(int x=360;x<=640;x+=32)for(int y=650;y<=990;y+=32){
                        old.map(x,y,0,false,ref,0);fresh.map(x,y,0,false,v,0);
                        check(dist(v[0],v[1],ref[0],ref[1])==0,"active contact map exact");
                    }
                }
                if(t.time==0||t.mode==Transport.Mode.FINISHED){
                    check(Arrays.equals(next,base),"checkpoint state exact");
                    old.map(850,1260,0,true,ref,0);fresh.map(850,1260,0,true,v,0);check(dist(v[0],v[1],ref[0],ref[1])==0,"checkpoint hand exact");
                }
                if(frames%3==0||t.mode==Transport.Mode.HELD){
                    k=0;for(int y=0;y<=BH;y++)for(int x=0;x<=BW;x++,k++){
                        old.map(x*16,y*16,w[k],true,oldBody,k*2);fresh.map(x*16,y*16,w[k],true,newBody,k*2);
                        check(Float.isFinite(newBody[k*2])&&Float.isFinite(newBody[k*2+1]),"finite body mesh");
                        check(dist(oldBody[k*2],oldBody[k*2+1],newBody[k*2],newBody[k*2+1])<32,"bounded extra body displacement");
                    }
                    float oldArea=minArea(oldBody,BW,BH),newArea=minArea(newBody,BW,BH);
                    check(oldArea>0&&newArea>0,"body fold at t="+t.time+" base="+oldArea+" new="+newArea);minBody=Math.min(minBody,newArea);
                    for(int side=0;side<2;side++){
                        int idx=lo+side;short[] f=side==0?flow.forward[lo]:flow.backward[lo];float fraction=side==0?mix:1-mix;
                        arm(old,local,idx,f,fraction,oldArm);arm(fresh,local,idx,f,fraction,newArm);
                        float oa=minArea(oldArm,ArmFlow.W,ArmFlow.H),na=minArea(newArm,ArmFlow.W,ArmFlow.H);
                        check(oa>0&&na>0,"arm fold at "+t.time+" base="+oa+" new="+na);minArm=Math.min(minArm,na);
                    }
                    checked++;
                }
                if(t.mode==Transport.Mode.FINISHED)break;
                if(t.mode==Transport.Mode.HELD){
                    if(held==0)t.blink();
                    double f=t.faceTime,sp=t.speechTime;t.tick(setting[1]);
                    check(t.time==Transport.GRIP&&t.faceTime>f&&t.speechTime>sp,"held face time independent");
                    if(++held>=30)t.release();
                }else t.tick(setting[1]);
                frames++;check(frames<3000,"transport terminated");
            }
        }
        check(maxPassive>5&&maxPassive<24,"visible bounded passive arm");
        check(maxHead>1&&maxHip>1,"whole body moves");
        System.out.printf(Locale.US,"PASS V4.9 %d actual-track geometry samples, minimum triangle cross areas body %.2f arm %.2f; peak extra native px passive %.2f head %.2f hips %.2f; exact contact/rest and shared face affine.%n",checked,minBody,minArm,maxPassive,maxHead,maxHip);
    }
}
