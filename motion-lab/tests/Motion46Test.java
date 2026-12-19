package com.starai.motionlab;
import java.io.*;
public final class Motion46Test {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        ArmFlow flow=new ArmFlow(new FileInputStream(args[0]),85);
        check(flow.forward.length==84&&flow.backward.length==84,"84 pairs");
        check(flow.forward[0].length==ArmFlow.COORDS,"grid count");
        check(ArmFlow.mix(0,0,1)==0&&ArmFlow.mix(1,0,1)==1&&ArmFlow.mix(.25f,0,1)==.25f,"endpoints");
        float[] raw=new float[20],state=raw.clone(),v=new float[2],a=new float[6];
        raw[0]=1;raw[1]=2;raw[2]=3;raw[3]=1;raw[4]=4;raw[5]=2;raw[6]=1;raw[8]=6;raw[15]=4;
        LiveMotion live=new LiveMotion();live.reset(raw);
        float[] first=null;boolean changed=false;
        for(int i=0;i<1200;i++){
            System.arraycopy(raw,0,state,0,20);live.apply(state,i%13==0?.1:1./60,Transport.Mode.HELD,1);
            check(state[0]==1,"held contact progress");
            for(float f:state)check(Float.isFinite(f),"finite");
            if(i==0)first=state.clone();
            else if(Math.abs(state[7]-first[7])>.5f)changed=true;
            check(Math.abs(state[7])<2,"bounded breath");
            check(Math.abs(state[15]-4)<.001f,"held bag contact");
            MeshMath.Map m=new MeshMath.Map(state);m.headAffine(a);
            m.map(543,350,0,false,v,0);
            check(Math.abs(v[0]-(a[0]*543+a[2]*350+a[4]))<.001f&&Math.abs(v[1]-(a[1]*543+a[3]*350+a[5]))<.001f,"common face affine");
        }
        check(changed,"held breath continues");
        System.arraycopy(raw,0,state,0,20);live.apply(state,.1,Transport.Mode.PAUSED,1);
        for(int i=0;i<20;i++)check(state[i]==raw[i],"paused unmodified");
        System.out.println("PASS arm correspondence, endpoints, bounded live hold, locked contact, face transform and pause.");
    }
}
