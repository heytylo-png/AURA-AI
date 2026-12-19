package com.starai.motionlab;

/** Forward map of the authored V4.5 controls. Runtime geometry; no full-body frames. */
final class MeshMath {
    static final int N=20;
    static float clamp(float x){return Math.max(0,Math.min(1,x));}
    static float ss(float x){float t=clamp(x);return t*t*(3-2*t);}
    static float win(float v,float a,float b,float c,float d){return ss((v-a)/(b-a))*ss((d-v)/(d-c));}
    static float radians(float d){return (float)(d*Math.PI/180);}
    private static final float[] POLY={127,1158,145,1110,168,1072,169,1047,190,1010,209,990,225,982,249,984,286,992,322,1001,338,1009,353,1012,367,1027,369,1045,362,1087,351,1105,354,1132,369,1192,372,1241,347,1248,319,1241,302,1244,286,1251,256,1247,225,1236,215,1230,222,1285,222,1301,159,1300,147,1283,153,1250,164,1220,143,1203,128,1181};
    static float bagWeight(float x,float y) {
        if(x<85||x>585||y<790||y>1345)return 0;
        boolean in=false;float best=Float.POSITIVE_INFINITY;
        for(int i=0,j=POLY.length-2;i<POLY.length;j=i,i+=2){
            float ax=POLY[j],ay=POLY[j+1],bx=POLY[i],by=POLY[i+1];
            if((ay>y)!=(by>y)&&x<(bx-ax)*(y-ay)/(by-ay)+ax)in=!in;
            float dx=bx-ax,dy=by-ay,k=clamp(((x-ax)*dx+(y-ay)*dy)/(dx*dx+dy*dy));
            float u=x-(ax+k*dx),v=y-(ay+k*dy);best=Math.min(best,u*u+v*v);
        }
        return in?1:1-ss((float)Math.sqrt(best)/36);
    }
    static final class Map {
        final float[] s; final float ct,st,ch,sh,bagSway; final Motion49 whole; float neckX,neckY;
        final float[] cs=new float[20],sn=new float[20];
        Map(float[] state){this(state,0);}
        Map(float[] state,float sway){this(state,sway,null);}
        Map(float[] state,float sway,Motion49 coordination){
            s=state;bagSway=sway;whole=coordination;ct=(float)Math.cos(radians(s[1]));st=(float)Math.sin(radians(s[1]));
            ch=(float)Math.cos(radians(s[5]));sh=(float)Math.sin(radians(s[5]));
            for(int i=11;i<20;i++){cs[i]=(float)Math.cos(radians(s[i]));sn[i]=(float)Math.sin(radians(s[i]));}
            neckX=bodyX(543,446);neckY=bodyY(543,446);
        }
        float weight(float y){return 1-ss((y-800)/320);}
        float band(float y){return ss((y-425)/85)*(1-ss((y-600)/330));}
        float active(float x){float q=(x-345)/205;return (float)Math.exp(-q*q);}
        float passive(float x){float q=(x-755)/205;return (float)Math.exp(-q*q);}
        float bodyX(float x,float y){
            float u=x-543,v=y-1005,w=weight(y);
            return x+((ct-1)*u-st*v+s[2])*w+s[4]*band(y)*(.16f*active(x)-.055f*passive(x));
        }
        float bodyY(float x,float y){
            float u=x-543,v=y-1005,w=weight(y);
            return y+(st*u+(ct-1)*v-s[3]-s[7])*w+s[4]*band(y)*(-active(x)+.24f*passive(x));
        }
        void map(float x,float y,float bw,boolean accessories,float[] out,int o){
            mapBase(x,y,bw,accessories,out,o);
            if(whole!=null)whole.apply(x,y,accessories,out,o);
        }
        private void mapBase(float x,float y,float bw,boolean accessories,float[] out,int o){
            if(accessories&&y<600){
                float a=win(x,260,295,335,530)*win(y,0,15,173,214)*(1-ss((x-380)/130));
                x+=a*s[8];y+=a*s[8]*.23f;
                a=win(x,270,310,375,427)*win(y,155,240,405,450)*ss((y-155)/134);
                x+=a*s[9];y+=a*s[9]*.22f;
                a=win(x,662,704,770,840)*win(y,140,235,385,455)*ss((y-140)/155);
                x+=a*s[10];y-=a*s[10]*.18f;
                // Each local displacement is constrained to the matching artwork window.
                float w=win(x,427,439,462,474)*win(y,348,359,387,399),u=x-450,v=y-352;
                x+=((cs[11]-1)*u-sn[11]*v)*w;y+=(sn[11]*u+(cs[11]-1)*v)*w;
                w=win(x,620,632,656,665)*win(y,344,355,379,394);u=x-645;v=y-346;
                x+=((cs[12]-1)*u-sn[12]*v)*w;y+=(sn[12]*u+(cs[12]-1)*v)*w;
                float wl=win(x,495,511,541,550)*win(y,516,538,567,582),wr=win(x,550,560,595,611)*win(y,516,538,567,582);
                float ul=x-542,ur=x-558;v=y-515;
                x+=((cs[13]-1)*ul-sn[13]*v)*wl+((cs[14]-1)*ur-sn[14]*v)*wr;
                y+=(sn[13]*ul+(cs[13]-1)*v)*wl+(sn[14]*ur+(cs[14]-1)*v)*wr;
            }
            if(accessories&&y>=790&&y<=1360&&x<620){
                float w=win(x,137,155,221,241)*win(y,1130,1155,1300,1320),u=x-210,v=y-1135;
                x+=((cs[18]-1)*u-sn[18]*v)*w;y+=(sn[18]*u+(cs[18]-1)*v)*w;
                w=win(x,294,312,369,389)*win(y,1090,1128,1241,1265);u=x-339;v=y-1098;
                x+=((cs[19]-1)*u-sn[19]*v)*w;y+=(sn[19]*u+(cs[19]-1)*v)*w;
                u=x-345;v=y-1030;
                float k=ss((y-815)/215),near=ss((y-960)/70);
                float lateral=1-ss((Math.abs(x-(345+(1030-y)*.614f))-18)/26);
                float sw=lateral*ss((y-815)/50)*(1-ss((y-1035)/30));
                float bx=s[15]+(cs[17]-1)*u-sn[17]*v,by=s[16]+sn[17]*u+(cs[17]-1)*v;
                float sx=(s[15]*k-sn[17]*v*near*k)*sw,sy=(s[16]*k+sn[17]*u*near*k)*sw;
                if(bagSway!=0)x+=Motion48.bagOffset(x,y,bw,bagSway);
                x+=bx*bw+sx*(1-bw);y+=by*bw+sy*(1-bw);
            }
            float hWeight=1-ss((y-408)/87);
            // Rigid head and anchored lower body avoid redundant torso evaluation.
            float u=x-543,v=y-446;
            float hX=ch*u-sh*v+neckX,hY=sh*u+ch*v+neckY+s[6];
            if(hWeight>=1){out[o]=hX;out[o+1]=hY;return;}
            float bodyWeight=weight(y);
            if(bodyWeight==0&&hWeight==0){out[o]=x;out[o+1]=y;return;}
            float shoulder=s[4]*band(y),a=0,p=0;
            if(shoulder!=0){a=active(x);p=passive(x);}
            float lowerV=y-1005;
            float bX=x+((ct-1)*u-st*lowerV+s[2])*bodyWeight+shoulder*(.16f*a-.055f*p);
            float bY=y+(st*u+(ct-1)*lowerV-s[3]-s[7])*bodyWeight+shoulder*(-a+.24f*p);
            out[o]=bX*(1-hWeight)+hX*hWeight;out[o+1]=bY*(1-hWeight)+hY*hWeight;
        }
        void headAffine(float[] out){
            out[0]=ch;out[1]=sh;out[2]=-sh;out[3]=ch;
            out[4]=neckX-ch*543+sh*446;out[5]=neckY+s[6]-sh*543-ch*446;
        }
    }
}
