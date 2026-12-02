package com.winlator.games;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;

final class RetryDetector {
    private static final class Label {
        final int l,t,r,b,w,h;
        final byte[] samples;
        Label(DataInputStream in) throws IOException {
            l=in.readInt()-616; t=in.readInt()-426; r=in.readInt()-616; b=in.readInt()-426;
            w=in.readInt(); h=in.readInt(); samples=new byte[w*h]; in.readFully(samples);
        }
    }
    static final class Target {
        final int x,y,width;
        final boolean hovered;
        Target(int left,int top,int width,boolean hovered) {
            this.width=width;
            x=left+(int)Math.round(width*(714.0-616)/297);
            y=top+(int)Math.round(width*(519.0-426)/297);
            this.hovered=hovered;
        }
        boolean same(Target other) {
            return other!=null && Math.abs(other.x-x)<=3 && Math.abs(other.y-y)<=3 && Math.abs(other.width-width)<=4;
        }
    }
    private final Label[] labels=new Label[4];
    RetryDetector(InputStream templates) throws IOException {
        try(DataInputStream in=new DataInputStream(templates)) {
            for(int i=0;i<labels.length;i++) labels[i]=new Label(in);
        }
    }
    private static boolean blue(int p) {
        int r=p>>16&255,g=p>>8&255,b=p&255;
        return r<55 && g>75 && g<165 && b>=173 && b-g>60;
    }
    private static int gray(int p) {return ((p>>16&255)*77+(p>>8&255)*150+(p&255)*29)>>8;}
    private static double correlation(Label a,int[] px,int stride,int left,int top,double scale,int dx,int dy) {
        double wx=(a.r-a.l)*scale/a.w,hy=(a.b-a.t)*scale/a.h;
        double x0=left+a.l*scale+dx,y0=top+a.t*scale+dy;
        double u=0,v=0,uu=0,vv=0,uv=0; int n=a.w*a.h;
        for(int j=0;j<a.h;j++) for(int i=0;i<a.w;i++) {
            int x1=(int)(x0+(i+.25)*wx),x2=(int)(x0+(i+.75)*wx);
            int y1=(int)(y0+(j+.25)*hy)*stride,y2=(int)(y0+(j+.75)*hy)*stride;
            double l=(gray(px[y1+x1])+gray(px[y1+x2])+gray(px[y2+x1])+gray(px[y2+x2]))*.25;
            int ref=a.samples[j*a.w+i]&255;
            u+=l;v+=ref;uu+=l*l;vv+=ref*ref;uv+=l*ref;
        }
        double denom=(uu-u*u/n)*(vv-v*v/n);
        return denom>0?(uv-u*v/n)/Math.sqrt(denom):0;
    }
    private Target match(int[] px,int w,int h,int left,int top,int width) {
        double scale=width/297.0;
        int jitter=Math.max(2,(int)Math.ceil(2.5*scale));
        if(left-8*scale-jitter<0 || top-178*scale-jitter<0 || left+width+3>w || top+105*scale+jitter>=h)return null;
        double[] minimum={.67,.57,.64,.67};
        for(int k=0;k<labels.length;k++) {
            boolean found=false;
            for(int dy=-jitter;dy<=jitter&&!found;dy++) for(int dx=-jitter;dx<=jitter;dx++)
                if(correlation(labels[k],px,w,left,top,scale,dx,dy)>=minimum[k]){found=true;break;}
            if(!found)return null;
        }
        // The Retry text is underlined when Epic's own mouse pointer hovers over it.
        int x1=left+(int)Math.round(width*.197),x2=left+(int)Math.round(width*.472);
        boolean hover=false;
        for(int y=top+(int)Math.round(width*.319);y<=top+(int)Math.round(width*.345);y++){
            int lit=0;for(int x=x1;x<=x2;x++) if(gray(px[y*w+x])>=78)lit++;
            if(lit>=.85*(x2-x1+1)){hover=true;break;}
        }
        return new Target(left,top,width,hover);
    }
    Target find(int[] px,int w,int h) {
        HashSet<String> seen=new HashSet<>();Target only=null;
        for(int y=0;y<h;y+=3) {
            int row=y*w;
            for(int x=0;x<w;) {
                if(!blue(px[row+x])){x++;continue;}
                int left=x++;while(x<w&&blue(px[row+x]))x++;
                int width=x-left;if(width<115||width>w*.70)continue;
                int probe=left+width/12,top=y,bottom=y;
                while(top>0&&blue(px[(top-1)*w+probe]))top--;
                while(bottom+1<h&&blue(px[(bottom+1)*w+probe]))bottom++;
                int height=bottom+1-top;
                if(height<width*.12||height>width*.16)continue;
                // Recover the full width below the rounded top corners.
                int edge=(top+Math.max(2,height/5))*w,mid=left+width/12;
                if(!blue(px[edge+mid]))continue;
                int right=mid;left=mid;
                while(left>0&&blue(px[edge+left-1]))left--;
                while(right+1<w&&blue(px[edge+right+1]))right++;
                width=right-left+1;
                if(!seen.add(left+"/"+top+"/"+width))continue;
                Target t=match(px,w,h,left,top,width);
                if(t!=null){if(only!=null&&!only.same(t))return null;only=t;}
            }
        }
        return only;
    }
}
