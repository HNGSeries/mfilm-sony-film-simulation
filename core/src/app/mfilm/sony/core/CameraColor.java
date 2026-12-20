package app.mfilm.sony.core;

/**
 * Camera RGB to linear sRGB, built the dcraw way from an XYZ-to-camera matrix.
 * Matrices are Adobe DNG ColorMatrix2 values (x10000), as shipped in dcraw/LibRaw.
 *
 * {@link #rgbCam} is a port of dcraw cam_xyz_coeff() by Dave Coffin
 * (https://dechifro.org/dcraw/). The ILCE-5000 matrix is the "Sony ILCE" entry of
 * dcraw's adobe_coeff table.
 */
public final class CameraColor {
    private static final double[][] XYZ_RGB = {
        {0.412453, 0.357580, 0.180423},
        {0.212671, 0.715160, 0.072169},
        {0.019334, 0.119193, 0.950227},
    };

    private CameraColor() {
    }

    /**
     * Returns the XYZ->camera matrix for a model, or null when we do not have one yet.
     * Values from LibRaw src/tables/colordata.cpp (Adobe DNG ColorMatrix2, x10000), matched by exact model:
     * ILCE-5000, ILCE-5100, ILCE-6000 and ILCE-QX1 share LibRaw's "ILCE-" entry; ILCE-6300 and ILCE-6500
     * have their own (identical) entries; ILCE-7 and ILCE-7M2 share one, as do ILCE-7S and ILCE-7SM2,
     * ILCE-7RM2 and DSC-RX1RM2, DSC-RX100M3/M4/M5 ("DSC-RX100M"), DSC-RX10M2/M3 ("DSC-RX10"), and
     * NEX-5R, NEX-5T and NEX-6.
     */
    public static int[] camXyzFor(String model) {
        if (model == null) return null;
        String m = model.trim().toUpperCase();
        if (m.equals("ILCE-5000") || m.equals("ILCE-5100") || m.equals("ILCE-6000") || m.equals("ILCE-QX1")) {
            return new int[] {5991, -1456, -455, -4764, 12135, 2980, -707, 1425, 6701};
        }
        if (m.equals("ILCE-6300") || m.equals("ILCE-6500")) {
            return new int[] {5973, -1695, -419, -3826, 11797, 2293, -639, 1398, 5789};
        }
        if (m.equals("ILCE-7") || m.equals("ILCE-7M2")) {
            return new int[] {5271, -712, -347, -6153, 13653, 2763, -1601, 2366, 7242};
        }
        if (m.equals("ILCE-7R")) {
            return new int[] {4913, -541, -202, -6130, 13513, 2906, -1564, 2151, 7183};
        }
        if (m.equals("ILCE-7S") || m.equals("ILCE-7SM2")) {
            return new int[] {5838, -1430, -246, -3497, 11477, 2297, -748, 1885, 5778};
        }
        if (m.equals("ILCE-7RM2") || m.equals("DSC-RX1RM2")) {
            return new int[] {6629, -1900, -483, -4618, 12349, 2550, -622, 1381, 6514};
        }
        if (m.equals("DSC-RX100M3") || m.equals("DSC-RX100M4") || m.equals("DSC-RX100M5")) {
            return new int[] {6596, -2079, -562, -4782, 13016, 1933, -970, 1581, 5181};
        }
        if (m.equals("DSC-RX10M2") || m.equals("DSC-RX10M3")) {
            return new int[] {6679, -1825, -745, -5047, 13256, 1953, -1580, 2422, 5183};
        }
        if (m.equals("NEX-5R") || m.equals("NEX-5T") || m.equals("NEX-6")) {
            return new int[] {6129, -1545, -418, -4930, 12490, 2743, -977, 1693, 6615};
        }
        return null;
    }

    /**
     * Black level to use when the file's SR2 block gave none: LibRaw's table says 800 for the RX100 III-V
     * (their 12-bit readout on the 14-bit scale), 512 for the others.
     */
    public static int defaultBlack(String model) {
        String m = model == null ? "" : model.trim().toUpperCase();
        if (m.equals("DSC-RX100M3") || m.equals("DSC-RX100M4") || m.equals("DSC-RX100M5")) return 800;
        return 512;
    }

    /** 3x3 camera->sRGB matrix (row-major); identity when {@code camXyz} is null. */
    public static float[] rgbCam(int[] camXyz) {
        if (camXyz == null) return new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1};
        double[][] camRgb = new double[3][3];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                double s = 0;
                for (int k = 0; k < 3; k++) s += camXyz[i * 3 + k] / 10000.0 * XYZ_RGB[k][j];
                camRgb[i][j] = s;
            }
        }
        for (int i = 0; i < 3; i++) {
            double n = camRgb[i][0] + camRgb[i][1] + camRgb[i][2];
            for (int j = 0; j < 3; j++) camRgb[i][j] /= n;
        }
        double[][] inv = invert(camRgb);
        float[] r = new float[9];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) r[i * 3 + j] = (float) inv[i][j];
        return r;
    }

    static double[][] invert(double[][] a) {
        double det = a[0][0] * (a[1][1] * a[2][2] - a[1][2] * a[2][1])
                - a[0][1] * (a[1][0] * a[2][2] - a[1][2] * a[2][0])
                + a[0][2] * (a[1][0] * a[2][1] - a[1][1] * a[2][0]);
        double[][] r = new double[3][3];
        r[0][0] = (a[1][1] * a[2][2] - a[1][2] * a[2][1]) / det;
        r[0][1] = (a[0][2] * a[2][1] - a[0][1] * a[2][2]) / det;
        r[0][2] = (a[0][1] * a[1][2] - a[0][2] * a[1][1]) / det;
        r[1][0] = (a[1][2] * a[2][0] - a[1][0] * a[2][2]) / det;
        r[1][1] = (a[0][0] * a[2][2] - a[0][2] * a[2][0]) / det;
        r[1][2] = (a[0][2] * a[1][0] - a[0][0] * a[1][2]) / det;
        r[2][0] = (a[1][0] * a[2][1] - a[1][1] * a[2][0]) / det;
        r[2][1] = (a[0][1] * a[2][0] - a[0][0] * a[2][1]) / det;
        r[2][2] = (a[0][0] * a[1][1] - a[0][1] * a[1][0]) / det;
        return r;
    }
}
