import android.os.ParcelFileDescriptor;
import com.winlator.xconnector.XInputStream;
import com.winlator.xserver.Drawable;
import com.winlator.xserver.ScreenInfo;
import com.winlator.xserver.XClient;
import com.winlator.xserver.XServer;
import com.winlator.xserver.extensions.Extension;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Paths;

public class BufferProbe {
    // Supply a normal DRI3 request and a real shareable fd to the released request handler.
    static class ImportRequest extends XInputStream {
        final ByteBuffer bytes = ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN);
        final int fd;
        ImportRequest(int opcode, int id, int window, int width, int height, int fd) {
            super(-1, 128);
            this.fd = fd;
            bytes.putInt(id).putInt(window).putInt(opcode == 2 ? width * height * 4 : 0);
            bytes.putShort((short) width).putShort((short) height);
            if (opcode == 2) bytes.putShort((short)(width * 4)).put((byte)24).put((byte)32);
            else {
                bytes.putInt(width * 4).putInt(0);
                bytes.position(bytes.position() + 24);
                bytes.put((byte)24);
            }
            bytes.rewind();
        }
        @Override public int readInt() { return bytes.getInt(); }
        @Override public short readShort() { return bytes.getShort(); }
        @Override public byte readByte() { return bytes.get(); }
        @Override public void skip(int n) { bytes.position(bytes.position() + n); }
        @Override public int getAncillaryFd() { return fd; }
    }

    static boolean mapped(File file) throws Exception {
        for (String line : Files.readAllLines(Paths.get("/proc/self/maps")))
            if (line.endsWith(file.getPath())) return true;
        return false;
    }

    public static void run(String version) throws Exception {
        boolean patched = version.equals("patched");
        for (int[] size : new int[][] {{480,480},{800,600},{1024,768}}) {
            XServer server = new XServer(null, new ScreenInfo(size[0], size[1]));
            Extension dri = server.getExtensionByName("DRI3");
            for (int opcode : new int[] {2,7}) {
                for (boolean disconnect : new boolean[] {false,true}) {
                    XClient client = new XClient(0, -1, server);
                    int id = client.resourceIDBase + 1;
                    File file = File.createTempFile("game-desk-pixmap-", ".bin", new File("/data/local/tmp"));
                    try (RandomAccessFile pixels = new RandomAccessFile(file, "rw")) {
                        pixels.setLength(size[0] * size[1] * 4L);
                        pixels.write(37);
                        int fd = ParcelFileDescriptor.dup(pixels.getFD()).detachFd();
                        client.setRequestData((byte)opcode);
                        ImportRequest input = new ImportRequest(opcode,id,server.windowManager.rootWindow.id,size[0],size[1],fd);
                        try { dri.handleRequest(client,input,null); }
                        finally { input.destroy(); }
                        Drawable drawable = server.pixmapManager.getPixmap(id).drawable;
                        if (drawable.getData().get(0) != 37 || !mapped(file)) throw new AssertionError("import failed");
                        if (patched) drawable.setData(null); // GPU promotion can replace the original backing.
                        if (!disconnect) server.pixmapManager.freePixmap(id);
                        client.freeResources();
                        boolean retained = server.pixmapManager.getPixmap(id) != null;
                        boolean mapping = mapped(file);
                        System.out.println(version+" "+size[0]+"x"+size[1]+" opcode="+opcode+
                                " "+(disconnect ? "disconnect":"free")+" pixmapRetained="+retained+" mapped="+mapping);
                        if (retained != (disconnect && !patched) || retained != mapping) throw new AssertionError("unexpected lifetime");
                        if (retained) server.pixmapManager.freePixmap(id);
                    } finally { file.delete(); }
                }
            }
        }
    }
}
