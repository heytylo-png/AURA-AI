package com.starai.motionlab;

import android.content.Context;
import android.graphics.*;
import android.os.Debug;
import android.view.View;

/** Hardware Canvas, cached independent body/arm/face textures, native mesh vertices per frame. */
final class MotionView extends View {
    static final int BW=64,BH=96,AW=24,AH=36;
    final Transport control=new Transport();
    final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
    final float[] bodyVerts=new float[2*(BW+1)*(BH+1)],armVerts=new float[2*(AW+1)*(AH+1)];
    final float[] bagWeight=new float[(BW+1)*(BH+1)],state=new float[20],affine=new float[6],matrixValues=new float[9];
    final Matrix faceMatrix=new Matrix();
    MotionAssets data; boolean active; long last,metricStart; int frames; double cpuSum,wallSum; double cpuMs,wallMs,rate;
    Runnable report; int armIndex; double geometryTime=Double.NaN;
    MotionView(Context c) {
        super(c);setBackgroundColor(Color.rgb(34,37,45));
        int k=0;for(int j=0;j<=BH;j++)for(int i=0;i<=BW;i++)bagWeight[k++]=MeshMath.bagWeight(i*1024f/BW,j*1536f/BH);
    }
    void install(MotionAssets a){data=a;last=0;invalidate();}
    void setActive(boolean b){
        active=b;last=0;metricStart=0;frames=0;cpuSum=wallSum=0;
        if(!b)control.suspend();else invalidate();
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        if(data==null)return;
        long now=System.nanoTime(),cpu=Debug.threadCpuTimeNanos();
        Transport.Mode prev=control.mode;
        if(active&&last!=0)control.tick((now-last)/1e9);last=now;
        if(prev!=control.mode&&report!=null)post(report);
        if(control.time!=geometryTime){
        geometryTime=control.time;
        data.sample(control.time,state,affine);
        MeshMath.Map mesh=new MeshMath.Map(state);
        int k=0;for(int j=0;j<=BH;j++)for(int i=0;i<=BW;i++,k++)mesh.map(i*1024f/BW,j*1536f/BH,bagWeight[k],true,bodyVerts,k*2);
        armIndex=data.arm(state[0]);MotionAssets.Patch arm=data.arms[armIndex];k=0;
        for(int j=0;j<=AH;j++)for(int i=0;i<=AW;i++,k++){
            mesh.map(arm.x+i*(float)arm.bitmap.getWidth()/AW,arm.y+j*(float)arm.bitmap.getHeight()/AH,0,false,armVerts,k*2);
        }
        }
        MotionAssets.Patch arm=data.arms[armIndex];
        float scale=Math.min(getWidth()/1024f,getHeight()/1536f);
        c.save();c.translate((getWidth()-1024*scale)/2,(getHeight()-1536*scale)/2);c.scale(scale,scale);
        c.drawBitmapMesh(data.body,BW,BH,bodyVerts,0,null,0,paint);
        c.drawBitmapMesh(arm.bitmap,AW,AH,armVerts,0,null,0,paint);
        // Open/rest face is in body art; transparent patches use the common head affine.
        matrixValues[0]=affine[0];matrixValues[1]=affine[2];matrixValues[2]=affine[4];
        matrixValues[3]=affine[1];matrixValues[4]=affine[3];matrixValues[5]=affine[5];
        matrixValues[6]=0;matrixValues[7]=0;matrixValues[8]=1;
        faceMatrix.setValues(matrixValues);c.concat(faceMatrix);
        draw(c,data.eyes[control.eye()]);
        int mouth=control.script?data.speech(control.speechTime):control.manualMouth;
        if(mouth>=0&&mouth<data.mouths.length)draw(c,data.mouths[mouth]);
        c.restore();
        long end=System.nanoTime();long scheduled=Debug.threadCpuTimeNanos()-cpu;
        if(metricStart==0)metricStart=now;
        frames++;cpuSum+=Math.max(0,scheduled)/1e6;wallSum+=(end-now)/1e6;
        if(end-metricStart>=1_000_000_000L){
            rate=frames*1e9/(end-metricStart);cpuMs=cpuSum/frames;wallMs=wallSum/frames;
            frames=0;cpuSum=wallSum=0;metricStart=end;if(report!=null)report.run();
        }
        if(active)postInvalidateOnAnimation();
    }
    private void draw(Canvas c,MotionAssets.Patch p){if(p!=null)c.drawBitmap(p.bitmap,p.x,p.y,paint);}
}
