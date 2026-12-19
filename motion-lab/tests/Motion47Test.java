package com.starai.motionlab;
public final class Motion47Test {
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    public static void main(String[] args){
        double prev=-1;
        for(int i=0;i<=5800;i++){
            double t=i/1000.,mapped=CoordinatedMotion.tempo(t);
            check(mapped>=prev&&mapped>=0&&mapped<=Transport.END,"monotone timing");
            if(i>0)check(mapped-prev<.0019,"bounded timing speed");
            prev=mapped;
        }
        check(Math.abs(CoordinatedMotion.tempo(Transport.GRIP)-Transport.GRIP)<1e-12,"exact grip");
        check(CoordinatedMotion.tempo(0)==0&&CoordinatedMotion.tempo(5.8)==5.8,"loop endpoints");
        Transport t=new Transport();t.coordinated=true;t.setHold(true);t.setMouth(1);t.toggle();
        while(t.mode!=Transport.Mode.HELD)t.tick(1./60);
        check(t.time==Transport.GRIP,"hold");t.release();double face=t.faceTime;
        t.tick(.06);check(t.time>Transport.GRIP&&t.time<Transport.GRIP+.03,"ease starts slowly");
        check(Math.abs(t.faceTime-face-.06)<1e-10,"independent face");
        t.tick(.06);t.tick(.06);t.tick(.06);
        check(Math.abs(t.time-Transport.GRIP-.12)<1e-9,"release integral");
        t.tick(.06);check(Math.abs(t.time-Transport.GRIP-.18)<1e-9,"normal speed resumed");
        CoordinatedMotion c=new CoordinatedMotion();float[] s=new float[20],raw=new float[20];
        raw[0]=1;raw[15]=5;raw[16]=-9;raw[17]=-1.4f;c.reset(0);
        boolean moves=false;
        for(int i=0;i<900;i++){
            System.arraycopy(raw,0,s,0,20);
            c.apply(s,Transport.GRIP,i%7==0?.1:1./60,Transport.Mode.HELD);
            for(float a:s)check(Float.isFinite(a),"finite spring");
            check(s[0]==raw[0]&&s[15]==raw[15]&&s[16]==raw[16]&&s[17]==raw[17],"grip channels unchanged");
            check(Math.abs(s[1])<=.68f&&Math.abs(s[2])<=2.8f&&Math.abs(s[4])<=2.8f,"bounded body response");
            if(Math.abs(s[1])>.1f)moves=true;
        }
        check(moves,"coordinated weight shift");
        // Explicitly seek from a held gesture to rest without transferring momentum.
        c.reset(0);float[] rest=new float[20];c.apply(rest,0,0,Transport.Mode.IDLE);
        for(float a:rest)check(a==0,"reset no jump");
        System.out.println("PASS V4.7 monotone timing, exact grip, integrated release, face clock, bounded coordination and contact.");
    }
}
