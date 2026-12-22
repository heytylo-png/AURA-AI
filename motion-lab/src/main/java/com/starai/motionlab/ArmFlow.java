package com.starai.motionlab;

import java.io.*;
import java.util.zip.GZIPInputStream;

/** Adjacent-pose landmark correspondence; 1/64 native pixel, bidirectional. */
final class ArmFlow {
    static final int W=32,H=48,COORDS=2*(W+1)*(H+1);
    final short[][] forward,backward;
    ArmFlow(InputStream stream,int count) throws IOException {
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))){
            if(in.readInt()!=0x41524d36||read(in)!=W||read(in)!=H||read(in)!=count-1)throw new IOException("Arm correspondence mismatch");
            forward=new short[count-1][COORDS];backward=new short[count-1][COORDS];
            for(int i=0;i<count-1;i++){
                for(short[] dest:new short[][]{forward[i],backward[i]})for(int j=0;j<dest.length;j++){
                    dest[j]=Short.reverseBytes(in.readShort());
                    if(Math.abs((int)dest[j])>32*64)throw new IOException("Arm correspondence out of bounds");
                }
            }
            if(in.read()!=-1)throw new IOException("Extra arm correspondence data");
        }
    }
    static int read(DataInputStream in)throws IOException{return Short.toUnsignedInt(Short.reverseBytes(in.readShort()));}
    static float mix(float p,float lo,float hi){return hi<=lo?0:Math.max(0,Math.min(1,(p-lo)/(hi-lo)));}
}
