package com.starai.motionlab;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;

/** All assets are packaged locally. No URI, disk cache, network or user-data access. */
final class MotionAssets {
    static final String[] BODY={"torso_deg","torso_shift_px","lift_px","active_shoulder_px","head_deg","head_nod_px","breath_px"};
    static final String[] SEC={"ahoge","hair_l","hair_r","ear_l","ear_r","bow_l","bow_r"};
    static final String[] BAG={"bag_x_px","bag_y_px","bag_roll_deg","red_tassel_deg","white_tassel_deg"};
    static final String[] MOUTHS={"rest","closed","wide","open","round","mid","consonant","fv"};
    static final class Patch {
        final Bitmap bitmap;final float x,y,p;
        Patch(Bitmap b,float x,float y,float p){bitmap=b;this.x=x;this.y=y;this.p=p;}
    }
    final Bitmap body;
    final ArmFlow flow;
    final Patch[] arms,eyes,mouths;
    final float[][] track,face;
    final double[] speechTimes;final int[] speechMouths;
    final long bytes;
    MotionAssets(AssetManager manager) throws IOException,JSONException {
        Map<String,Bitmap> images=new HashMap<>();String manifest=null;long decoded=0;
        try(ZipInputStream zip=new ZipInputStream(manager.open("motion.zip"))){
            byte[] buffer=new byte[16384];
            for(ZipEntry e;(e=zip.getNextEntry())!=null;){
                String name=e.getName();ByteArrayOutputStream out=new ByteArrayOutputStream();
                for(int n;(n=zip.read(buffer))!=-1;){out.write(buffer,0,n);if(out.size()>8_000_000)throw new IOException("Oversized asset "+name);}
                byte[] data=out.toByteArray();
                if(name.equals("motion.json"))manifest=new String(data,java.nio.charset.StandardCharsets.UTF_8);
                else {
                    BitmapFactory.Options opt=new BitmapFactory.Options();opt.inPreferredConfig=Bitmap.Config.ARGB_8888;opt.inScaled=false;
                    Bitmap b=BitmapFactory.decodeByteArray(data,0,data.length,opt);
                    if(b==null)throw new IOException("Cannot decode "+name);
                    decoded+=b.getAllocationByteCount();
                    if(decoded>110L*1024*1024)throw new IOException("Motion cache exceeds 110 MiB");
                    images.put(name,b);
                }
                zip.closeEntry();
            }
        }
        if(manifest==null)throw new IOException("Missing motion.json");
        JSONObject m=new JSONObject(manifest);body=images.get("body.png");
        if(body==null||body.getWidth()!=1024||body.getHeight()!=1536)throw new IOException("Bad body size");
        JSONArray a=m.getJSONArray("arms");arms=new Patch[a.length()];
        for(int i=0;i<arms.length;i++){JSONObject e=a.getJSONObject(i);arms[i]=patch(images,e,(float)e.getDouble("p"));if(arms[i].bitmap.getWidth()!=e.getInt("w")||arms[i].bitmap.getHeight()!=e.getInt("h"))throw new IOException("Wrong arm dimensions");}
        flow=new ArmFlow(manager.open("arm_flow.bin.gz"),arms.length);
        eyes=new Patch[]{null,patch(images,m.getJSONObject("blink").getJSONObject("half"),0),patch(images,m.getJSONObject("blink").getJSONObject("closed"),0)};
        mouths=new Patch[MOUTHS.length];
        for(int i=1;i<mouths.length;i++)mouths[i]=patch(images,m.getJSONObject("mouths").getJSONObject(MOUTHS[i]),0);
        JSONArray samples=m.getJSONArray("samples");
        if(samples.length()!=349||m.getInt("fps")!=60)throw new IOException("Unexpected track");
        track=new float[samples.length()][20];face=new float[samples.length()][6];
        for(int i=0;i<samples.length();i++){
            JSONObject e=samples.getJSONObject(i);float[] t=track[i];t[0]=(float)e.getDouble("progress");
            read(t,1,e.getJSONObject("body"),BODY);read(t,8,e.getJSONObject("secondary"),SEC);read(t,15,e.getJSONObject("bag"),BAG);
            JSONArray f=e.getJSONArray("face");for(int j=0;j<6;j++)face[i][j]=(float)f.getDouble(j);
        }
        JSONArray speech=m.getJSONArray("speechTrack");speechTimes=new double[speech.length()];speechMouths=new int[speech.length()];
        for(int i=0;i<speech.length();i++){JSONObject e=speech.getJSONObject(i);speechTimes[i]=e.getDouble("time");int j=Arrays.asList(MOUTHS).indexOf(e.getString("viseme"));speechMouths[i]=Math.max(0,j);}
        bytes=decoded;
    }
    private static Patch patch(Map<String,Bitmap> images,JSONObject e,float p) throws JSONException,IOException {
        Bitmap b=images.get(e.getString("image"));if(b==null)throw new IOException("Missing bitmap "+e.getString("image"));
        return new Patch(b,(float)e.getDouble("x"),(float)e.getDouble("y"),p);
    }
    private static void read(float[] dest,int start,JSONObject o,String[] keys) throws JSONException {for(int j=0;j<keys.length;j++)dest[start+j]=(float)o.getDouble(keys[j]);}
    void sample(double t,float[] state,float[] affine){
        double x=Math.max(0,Math.min(348,t*60));int a=(int)x,b=Math.min(348,a+1);float p=(float)(x-a);
        for(int i=0;i<20;i++)state[i]=track[a][i]+(track[b][i]-track[a][i])*p;
        for(int i=0;i<6;i++)affine[i]=face[a][i]+(face[b][i]-face[a][i])*p;
    }
    int armLower(float p){
        int lo=0,hi=arms.length-1;
        while(hi-lo>1){int mid=(hi+lo)/2;if(arms[mid].p<=p)lo=mid;else hi=mid;}
        return lo;
    }
    int arm(float p){
        int lo=armLower(p),hi=lo+1;
        return p-arms[lo].p<=arms[hi].p-p?lo:hi;
    }
    int speech(double t){
        double length=speechTimes[speechTimes.length-1]+1.0/24;
        t%=length;int i=Arrays.binarySearch(speechTimes,t);if(i<0)i=Math.max(0,-i-2);return speechMouths[i];
    }
}
