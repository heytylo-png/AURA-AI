package com.starai.motionlab;
public class MotionTest {
    static void check(boolean test,String msg){if(!test)throw new AssertionError(msg);}
    public static void main(String[] args){
        Transport t=new Transport();t.setHold(true);t.setMouth(1);t.toggle();
        for(int i=0;i<150;i++)t.tick(1.0/60);
        check(t.mode==Transport.Mode.HELD,"hold");check(t.time==Transport.GRIP,"exact grip");
        double face=t.faceTime,speech=t.speechTime;t.blink();t.tick(.06);
        check(t.eye()==2,"closed while held");check(t.time==Transport.GRIP,"body independent");
        check(t.faceTime>face&&t.speechTime>speech,"face clocks continue");t.release();t.tick(.1);check(t.time>Transport.GRIP,"release");
        t.loop=true;t.seek(5.78);t.toggle();t.tick(.1);check(t.time<1&&t.mode==Transport.Mode.PLAYING,"loop");
        t.setHold(false);t.loop=false;t.seek(5.78);t.toggle();t.tick(.1);check(t.mode==Transport.Mode.FINISHED&&t.time==Transport.END,"end");
        t.reset();check(t.time==0&&t.mode==Transport.Mode.IDLE,"reset");
        float[] state=new float[20],v=new float[2];MeshMath.Map map=new MeshMath.Map(state);
        for(int y=0;y<=1536;y+=16)for(int x=0;x<=1024;x+=16){
            map.map(x,y,MeshMath.bagWeight(x,y),true,v,0);
            check(Math.abs(v[0]-x)<.001f&&Math.abs(v[1]-y)<.001f,"identity at idle");
        }
        state[15]=4;state[16]=-9;state[17]=-1;map=new MeshMath.Map(state);
        map.map(540,700,MeshMath.bagWeight(540,700),true,v,0);
        check(Math.abs(v[0]-540)<.001f&&Math.abs(v[1]-700)<.001f,"locked upper strap");
        map.map(250,1120,MeshMath.bagWeight(250,1120),true,v,0);
        check(Math.hypot(v[0]-250,v[1]-1120)>1,"bag moves");
        check(Float.isFinite(v[0])&&Float.isFinite(v[1]),"finite");
        System.out.println("PASS native controller, independent face, exact grip, loop, idle mesh identity and anchored strap.");
    }
}
