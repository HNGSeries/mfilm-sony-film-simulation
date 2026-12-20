package app.mfilm.sony.dark;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Develops a camera JPEG on a computer the way the camera's darkroom does when a frame has no RAW (the HX
 * and WX zooms), with ImageIO standing in for the camera's BitmapRegionDecoder.
 *
 *   java -cp ... app.mfilm.sony.dark.JpegDevelopCli frame.JPG out.JPG portra400 [scale] [looks dir] [date stamp]
 */
public final class JpegDevelopCli {
    /** ImageIO, read a region at a time with subsampling, like BitmapRegionDecoder with inSampleSize. */
    static final class ImageIoSource implements FilmDeveloper.RgbSource {
        private final ImageReader reader;
        private final int w, h;

        ImageIoSource(File f) throws IOException {
            ImageInputStream in = ImageIO.createImageInputStream(f);
            Iterator<ImageReader> it = ImageIO.getImageReaders(in);
            if (!it.hasNext()) throw new IOException("no JPEG reader");
            reader = it.next();
            reader.setInput(in);
            w = reader.getWidth(0);
            h = reader.getHeight(0);
        }

        public int width() {
            return w;
        }

        public int height() {
            return h;
        }

        public int orientation() {
            return 1;
        }

        public void read(int y, int rows, int sample, int[] out, int outW) throws IOException {
            ImageReadParam p = reader.getDefaultReadParam();
            p.setSourceRegion(new Rectangle(0, y, Math.min(w, outW * sample), Math.min(rows, h - y)));
            p.setSourceSubsampling(sample, sample, 0, 0);
            BufferedImage b = reader.read(0, p);
            int n = Math.min(rows / sample, b.getHeight());
            int ww = Math.min(outW, b.getWidth());
            for (int r = 0; r < n; r++) {
                for (int x = 0; x < ww; x++) out[r * outW + x] = b.getRGB(x, r) & 0xffffff;
            }
        }
    }

    public static void main(String[] a) throws Exception {
        File out = new File(a[1]);
        String key = a[2];
        FilmDeveloper.Options o = new FilmDeveloper.Options();
        if (a.length > 3) o.scale = Integer.parseInt(a[3]);
        String looks = a.length > 4 ? a[4] : "app/assets/looks";
        if (a.length > 5) o.stamp = a[5];
        o.grain = Integer.getInteger("grain", 1) != 0;
        FilmLook look = FilmLook.of(key);
        if (look == null) throw new IllegalArgumentException("no such film: " + key);
        InputStream in = new FileInputStream(new File(looks, key + ".lut"));
        byte[] lut;
        try {
            lut = FilmDeveloper.readLut(in);
        } finally {
            in.close();
        }
        FilmDeveloper.Result r = FilmDeveloper.developJpeg(new ImageIoSource(new File(a[0])), out, look, lut, o, null);
        System.out.println(out.getName() + " " + r.width + "x" + r.height + " ev=" + r.ev + " read=" + r.readMs
                + "ms total=" + r.totalMs + "ms decode=" + r.decodeMs + " pixel=" + r.pixelMs + " jpeg=" + r.jpegMs
                + " bytes=" + out.length());
    }
}
