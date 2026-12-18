package com.starai.motionlab;

import android.content.Context;
import android.graphics.*;
import android.os.Debug;
import android.view.View;

/** Cached original artwork, continuous arm correspondence and independent live secondary motion. */
final class MotionView extends View {
    static final int BW=64,BH=96,AW=ArmFlow.W,AH=ArmFlow.H;
    static final int FLAGS=Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG;
    final Transport control=new Transport();
    final LiveMotion live=new LiveMotion();
    final CoordinatedMotion coordination=new CoordinatedMotion();
    final Motion48 polish=new Motion48();
    final Motion49 whole=new Motion49();
    boolean coordinated49=true; final float[] localPoint=new float[2];
    final Paint paint=new Paint(FLAGS),blendA=new Paint(FLAGS),blendB=new Paint(FLAGS);
    final float[] bodyVerts=new float[2*(BW+1)*(BH+1)],armVerts=new float[ArmFlow.COORDS],armVertsB=new float[ArmFlow.COORDS];
    final float[] bagWeight=new float[(BW+1)*(BH+1)],state=new float[20],affine=new float[6],matrixValues=new float[9];
    final Matrix faceMatrix=new Matrix();final RectF blendBounds=new RectF();
    MotionAssets data; boolean active,enhanced=true,resetLive=true;
    long last,metricStart; int frames; double cpuSum,wallSum,wallMax,cpuMs,wallMs,peakMs,rate;
    Runnable report; int armIndex,armA,armB; float armMix; double geometryTime=Double.NaN;
    Transport.Mode geometryMode;
    MotionView(Context c) {
        super(c);control.coordinated=true;setBackgroundColor(Color.rgb(34,37,45));
        blendB.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        int k=0;for(int j=0;j<=BH;j++)for(int i=0;i<=BW;i++)bagWeight[k++]=MeshMath.bagWeight(i*1024f/BW,j*1536f/BH);
    }
    void install(MotionAssets a){data=a;last=0;invalidate();}
    void resetMetrics(){metricStart=0;frames=0;cpuSum=wallSum=wallMax=cpuMs=wallMs=peakMs=rate=0;}
    void setWholeBody(boolean b){if(coordinated49==b)return;coordinated49=b;resetLive=true;geometryTime=Double.NaN;resetMetrics();invalidate();}
    void resetGesture(){control.reset();resetLive=true;geometryTime=Double.NaN;resetMetrics();invalidate();}
    void seek(double time){control.seek(time);resetLive=true;geometryTime=Double.NaN;resetMetrics();invalidate();}
    void setActive(boolean b){
        active=b;last=0;resetMetrics();
        if(!b)control.suspend();else invalidate();
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        if(data==null)return;
        long now=System.nanoTime(),cpu=Debug.threadCpuTimeNanos();
        double dt=active&&last!=0?Math.max(0,Math.min(.1,(now-last)/1e9)):0;
        if(active)control.tick(dt);last=now;
        if(geometryMode!=control.mode){resetMetrics();if(report!=null)post(report);}
        // V4.7 pause freezes the exact visible pose. Explicit seek/reset still rebuild.
        boolean freeze=control.coordinated&&control.mode==Transport.Mode.PAUSED&&control.time==geometryTime&&!resetLive;
        if(freeze)geometryMode=control.mode;
        if(!freeze&&(control.time!=geometryTime||geometryMode!=control.mode||resetLive||enhanced&&active&&control.mode!=Transport.Mode.PAUSED)){
            geometryTime=control.time;geometryMode=control.mode;
            data.sample(control.coordinated?CoordinatedMotion.tempo(control.time):control.time,state,affine);
            if(resetLive){live.reset(state);coordination.reset(state[0]);polish.reset(state[0]);whole.reset(state[0]);resetLive=false;}
            if(enhanced)live.apply(state,dt,control.mode,control.speed);
            if(control.coordinated)coordination.apply(state,control.time,dt,control.mode);
            int lo=data.armLower(state[0]);
            armMix=ArmFlow.mix(state[0],data.arms[lo].p,data.arms[lo+1].p);
            polish.update(state,lo,armMix,dt,control.mode);
            if(coordinated49)whole.update(state,control.time,dt,control.mode);
            MeshMath.Map mesh=new MeshMath.Map(state,polish.bagSway,coordinated49?whole:null);
            if(enhanced)mesh.headAffine(affine);
            int k=0;for(int j=0;j<=BH;j++)for(int i=0;i<=BW;i++,k++)mesh.map(i*1024f/BW,j*1536f/BH,bagWeight[k],true,bodyVerts,k*2);
            armIndex=data.arm(state[0]);
            if(!enhanced||Math.round(armMix*255)==0||Math.round(armMix*255)==255){
                armA=armB=armIndex;armMix=0;
                armMesh(mesh,data.arms[armA],armVerts,null,0,enhanced?AW:24,enhanced?AH:36);
            }else{
                armA=lo;armB=lo+1;
                armMesh(mesh,data.arms[armA],armVerts,data.flow.forward[lo],armMix,AW,AH);
                armMesh(mesh,data.arms[armB],armVertsB,data.flow.backward[lo],1-armMix,AW,AH);
                bounds();
            }
        }
        float scale=Math.min(getWidth()/1024f,getHeight()/1536f);
        c.save();c.translate((getWidth()-1024*scale)/2,(getHeight()-1536*scale)/2);c.scale(scale,scale);
        c.drawBitmapMesh(data.body,BW,BH,bodyVerts,0,null,0,paint);
        if(armA==armB)c.drawBitmapMesh(data.arms[armA].bitmap,enhanced?AW:24,enhanced?AH:36,armVerts,0,null,0,paint);
        else {
            // Complementary premultiplied weights on an isolated layer, NOT two
            // source-over fades (which would make the cardigan/hand translucent).
            int a2=Math.round(armMix*255);
            blendA.setAlpha(255-a2);blendB.setAlpha(a2);
            int layer=c.saveLayer(blendBounds,null);
            c.drawBitmapMesh(data.arms[armA].bitmap,AW,AH,armVerts,0,null,0,blendA);
            c.drawBitmapMesh(data.arms[armB].bitmap,AW,AH,armVertsB,0,null,0,blendB);
            c.restoreToCount(layer);
        }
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
        double wall=(end-now)/1e6;
        frames++;cpuSum+=Math.max(0,scheduled)/1e6;wallSum+=wall;wallMax=Math.max(wallMax,wall);
        if(end-metricStart>=1_000_000_000L){
            rate=frames*1e9/(end-metricStart);cpuMs=cpuSum/frames;wallMs=wallSum/frames;peakMs=wallMax;
            frames=0;cpuSum=wallSum=wallMax=0;metricStart=end;if(report!=null)report.run();
        }
        if(active)postInvalidateOnAnimation();
    }
    private void armMesh(MeshMath.Map mesh,MotionAssets.Patch a,float[] out,short[] flow,float f,int w,int h){
        int k=0;float dx=a.bitmap.getWidth()/(float)w,dy=a.bitmap.getHeight()/(float)h;
        for(int j=0;j<=h;j++)for(int i=0;i<=w;i++,k++){
            float x=a.x+i*dx,y=a.y+j*dy;
            if(flow!=null){x+=flow[k*2]*f/64f;y+=flow[k*2+1]*f/64f;}
            polish.mapArm(x,y,localPoint,0);x=localPoint[0];y=localPoint[1];
            mesh.map(x,y,0,false,out,k*2);
        }
    }
    private void bounds(){
        float left=Float.POSITIVE_INFINITY,top=left,right=Float.NEGATIVE_INFINITY,bottom=right;
        for(int i=0;i<armVerts.length;i+=2){
            left=Math.min(left,Math.min(armVerts[i],armVertsB[i]));right=Math.max(right,Math.max(armVerts[i],armVertsB[i]));
            top=Math.min(top,Math.min(armVerts[i+1],armVertsB[i+1]));bottom=Math.max(bottom,Math.max(armVerts[i+1],armVertsB[i+1]));
        }
        blendBounds.set(left-2,top-2,right+2,bottom+2);
    }
    private void draw(Canvas c,MotionAssets.Patch p){if(p!=null)c.drawBitmap(p.bitmap,p.x,p.y,paint);}
}
