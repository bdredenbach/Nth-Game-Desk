package com.winlator.games.win11;

import android.content.Context;
import android.graphics.*;
import android.net.LocalSocket;
import android.view.*;
import android.view.inputmethod.*;
import android.text.InputType;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** RFB client for the private QEMU display socket. Only raw pixels and desktop resize are requested. */
final class VmScreen extends View {
    private final Object frameLock=new Object(), sendLock=new Object();
    private final RectF destination=new RectF();
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap frame;
    private DataOutputStream output;
    private int width, height;
    private byte[] row;
    private int[] colors;
    private volatile LocalSocket connected;

    VmScreen(Context app) {super(app);setFocusableInTouchMode(true);setBackgroundColor(0xff000000);}

    static final int SETUP_WINDOW=1, PROMPT_WINDOW=2;
    int setupWindow() {
        synchronized(frameLock) {
            if(frame==null) return 0;
            int purple=0, paper=0, console=0;
            for(int y=0;y<24;y++) for(int x=0;x<32;x++) {
                int rgb=frame.getPixel((2*x+1)*width/64,(2*y+1)*height/48);
                int red=Color.red(rgb), green=Color.green(rgb), blue=Color.blue(rgb);
                if(red<55 && green<24 && blue>52 && blue<140) purple++;
                if(red>228 && green>228 && blue>228) paper++;
                if(red>=5 && red<=32 && Math.abs(red-green)<4 && Math.abs(green-blue)<4) console++;
            }
            // The Setup desktop surrounds both windows. Firmware and first boot have black backgrounds.
            if(purple<10) return 0;
            if(console>165) return PROMPT_WINDOW;
            if(paper>185) return SETUP_WINDOW;
            return 0;
        }
    }

    void disconnect() {
        LocalSocket s=connected;
        if (s!=null) try {s.close();} catch(IOException ignored) {}
    }

    void display(LocalSocket s, Runnable ready) throws IOException {
        connected=s;
        try (DataInputStream in=new DataInputStream(new BufferedInputStream(s.getInputStream(),128*1024))) {
            DataOutputStream out=new DataOutputStream(s.getOutputStream());
            byte[] ver=new byte[12];in.readFully(ver);
            if (!"RFB 003.008\n".equals(new String(ver,StandardCharsets.US_ASCII))) throw new IOException("Unexpected display protocol.");
            out.write(ver);
            int count=in.readUnsignedByte();
            boolean local=false;
            for(int i=0;i<count;i++) if(in.readUnsignedByte()==1) local=true;
            if(!local) throw new IOException("Private display did not offer a connection.");
            out.writeByte(1);
            if(in.readInt()!=0) throw new IOException("Private display refused connection.");
            out.writeByte(1);
            resize(in.readUnsignedShort(),in.readUnsignedShort());
            skip(in,16);
            skip(in,in.readInt());
            // 32-bit little endian, 8 bits per color channel.
            out.write(new byte[]{0,0,0,0,32,24,0,1,0,(byte)255,0,(byte)255,0,(byte)255,16,8,0,0,0,0});
            out.writeByte(2);out.writeByte(0);out.writeShort(2);out.writeInt(0);out.writeInt(-223);
            synchronized(sendLock){output=out;}
            update(false);
            ready.run();
            while(!Thread.currentThread().isInterrupted()){
                int type=in.readUnsignedByte();
                if(type==0){
                    in.readByte();int rects=in.readUnsignedShort();
                    for(int i=0;i<rects;i++){
                        int x=in.readUnsignedShort(),y=in.readUnsignedShort(),w=in.readUnsignedShort(),h=in.readUnsignedShort(),encoding=in.readInt();
                        if(encoding==-223){resize(w,h);continue;}
                        if(encoding!=0 || x+w>width || y+h>height) throw new IOException("Invalid display update.");
                        for(int j=0;j<h;j++){
                            in.readFully(row,0,w*4);
                            for(int k=0;k<w;k++){
                                int n=k*4;
                                colors[k]=0xff000000 | ((row[n+2]&255)<<16) | ((row[n+1]&255)<<8) | (row[n]&255);
                            }
                            synchronized(frameLock){frame.setPixels(colors,0,w,x,y+j,w,1);}
                        }
                    }
                    postInvalidateOnAnimation();update(true);
                } else if(type==1){skip(in,3);skip(in,6*in.readUnsignedShort());}
                else if(type==3){skip(in,3);skip(in,in.readInt());}
                else if(type!=2) throw new IOException("Unknown display event "+type);
            }
        } finally {synchronized(sendLock){output=null;}connected=null;s.close();}
    }
    private static void skip(DataInputStream in,int n) throws IOException {
        if(n<0 || n>16*1024*1024)throw new IOException("Invalid display message size.");
        while(n>0){int k=in.skipBytes(n);if(k==0){in.readByte();k=1;}n-=k;}
    }
    private void resize(int w,int h) throws IOException {
        if(w<1 || h<1 || w>4096 || h>4096 || (long)w*h>8500000) throw new IOException("Unsupported display resolution.");
        synchronized(frameLock){width=w;height=h;frame=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);row=new byte[w*4];colors=new int[w];}
    }
    private void update(boolean incremental) throws IOException {
        synchronized(sendLock){output.writeByte(3);output.writeByte(incremental?1:0);output.writeShort(0);output.writeShort(0);output.writeShort(width);output.writeShort(height);}
    }
    @Override protected void onDraw(Canvas c){
        synchronized(frameLock){
            if(frame==null)return;
            float scale=Math.min(getWidth()/(float)width,getHeight()/(float)height);
            float x=(getWidth()-width*scale)/2,y=(getHeight()-height*scale)/2;
            destination.set(x,y,getWidth()-x,getHeight()-y);c.drawBitmap(frame,null,destination,paint);
        }
    }
    @Override public boolean onTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        if(action!=MotionEvent.ACTION_DOWN && action!=MotionEvent.ACTION_UP && action!=MotionEvent.ACTION_MOVE && action!=MotionEvent.ACTION_CANCEL)return true;
        int x,y;
        synchronized(frameLock){
            if(destination.isEmpty())return true;
            x=Math.max(0,Math.min(width-1,(int)((event.getX()-destination.left)*width/destination.width())));
            y=Math.max(0,Math.min(height-1,(int)((event.getY()-destination.top)*height/destination.height())));
        }
        synchronized(sendLock){try{if(output!=null){
            output.writeByte(5);output.writeByte(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL?0:1);
            output.writeShort(x);output.writeShort(y);
        }}catch(IOException ignored){}}
        if(action==MotionEvent.ACTION_UP)performClick();return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
    void stroke(int symbol){key(symbol,true);key(symbol,false);}
    private void key(int symbol,boolean down){
        synchronized(sendLock){try{if(output!=null){output.writeByte(4);output.writeByte(down?1:0);output.writeShort(0);output.writeInt(symbol);}}catch(IOException ignored){}}
    }
    private static int keysym(KeyEvent e){
        switch(e.getKeyCode()){
            case KeyEvent.KEYCODE_ENTER:return 0xff0d;
            case KeyEvent.KEYCODE_DEL:return 0xff08;
            case KeyEvent.KEYCODE_ESCAPE:return 0xff1b;
            case KeyEvent.KEYCODE_TAB:return 0xff09;
            case KeyEvent.KEYCODE_DPAD_LEFT:return 0xff51;
            case KeyEvent.KEYCODE_DPAD_UP:return 0xff52;
            case KeyEvent.KEYCODE_DPAD_RIGHT:return 0xff53;
            case KeyEvent.KEYCODE_DPAD_DOWN:return 0xff54;
            case KeyEvent.KEYCODE_SHIFT_LEFT:return 0xffe1;
            case KeyEvent.KEYCODE_SHIFT_RIGHT:return 0xffe2;
            case KeyEvent.KEYCODE_CTRL_LEFT:return 0xffe3;
            case KeyEvent.KEYCODE_ALT_LEFT:return 0xffe9;
            default:int c=e.getUnicodeChar();return c>255?0x1000000|c:c;
        }
    }
    @Override public boolean onKeyDown(int code,KeyEvent e){int s=keysym(e);if(s==0)return super.onKeyDown(code,e);key(s,true);return true;}
    @Override public boolean onKeyUp(int code,KeyEvent e){int s=keysym(e);if(s==0)return super.onKeyUp(code,e);key(s,false);return true;}
    @Override public boolean onCheckIsTextEditor(){return true;}
    @Override public InputConnection onCreateInputConnection(EditorInfo info){
        info.inputType=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
        info.imeOptions=EditorInfo.IME_FLAG_NO_EXTRACT_UI|EditorInfo.IME_ACTION_NONE;
        return new BaseInputConnection(this,false){
            @Override public boolean commitText(CharSequence s,int cursor){s.toString().codePoints().forEach(c->stroke(c>255?0x1000000|c:c));return true;}
            @Override public boolean deleteSurroundingText(int before,int after){for(int i=0;i<before;i++)stroke(0xff08);for(int i=0;i<after;i++)stroke(0xffff);return true;}
            @Override public boolean performEditorAction(int action){stroke(0xff0d);return true;}
        };
    }
}
