package com.fntv.lite;


/**
 * 纯 Java QR Code 编码器（Byte mode，纠错等级 M，版本 1..40 自动选择）。
 * 算法按 python-qrcode 8.2（RS_BLOCK_TABLE / util.py / main.py）转译，
 * 与 ZXing 的 QR 生成结果一致（纠错等级 M 时）。
 * 手搓版零第三方库，所以自己实现；只做 Byte mode（登录深链含中文和 &）。
 */
public final class QrCode {
    private QrCode() {
    }

    /* ======================= 数据表 ======================= */

    // 每版本一项 {count,total,data, count,total,data,...}（纠错等级 M）
    private static final int[][] RS_BLOCKS_M = {
        {1, 26, 16},   // 1
        {1, 44, 28},   // 2
        {1, 70, 44},   // 3
        {2, 50, 32},   // 4
        {2, 67, 43},   // 5
        {4, 43, 27},   // 6
        {4, 49, 31},   // 7
        {2, 60, 38, 2, 61, 39},   // 8
        {3, 58, 36, 2, 59, 37},   // 9
        {4, 69, 43, 1, 70, 44},   // 10
        {1, 80, 50, 4, 81, 51},   // 11
        {6, 58, 36, 2, 59, 37},   // 12
        {8, 59, 37, 1, 60, 38},   // 13
        {4, 64, 40, 5, 65, 41},   // 14
        {5, 65, 41, 5, 66, 42},   // 15
        {7, 73, 45, 3, 74, 46},   // 16
        {10, 74, 46, 1, 75, 47},   // 17
        {9, 69, 43, 4, 70, 44},   // 18
        {3, 70, 44, 11, 71, 45},   // 19
        {3, 67, 41, 13, 68, 42},   // 20
        {17, 68, 42},   // 21
        {17, 74, 46},   // 22
        {4, 75, 47, 14, 76, 48},   // 23
        {6, 73, 45, 14, 74, 46},   // 24
        {8, 75, 47, 13, 76, 48},   // 25
        {19, 74, 46, 4, 75, 47},   // 26
        {22, 73, 45, 3, 74, 46},   // 27
        {3, 73, 45, 23, 74, 46},   // 28
        {21, 73, 45, 7, 74, 46},   // 29
        {19, 75, 47, 10, 76, 48},   // 30
        {2, 74, 46, 29, 75, 47},   // 31
        {10, 74, 46, 23, 75, 47},   // 32
        {14, 74, 46, 21, 75, 47},   // 33
        {14, 74, 46, 23, 75, 47},   // 34
        {12, 75, 47, 26, 76, 48},   // 35
        {6, 75, 47, 34, 76, 48},   // 36
        {29, 74, 46, 14, 75, 47},   // 37
        {13, 74, 46, 32, 75, 47},   // 38
        {40, 75, 47, 7, 76, 48},   // 39
        {18, 75, 47, 31, 76, 48},   // 40
    };

    private static final int[][] PATTERN_POSITION = {
        {},  // 1
        {6, 18},  // 2
        {6, 22},  // 3
        {6, 26},  // 4
        {6, 30},  // 5
        {6, 34},  // 6
        {6, 22, 38},  // 7
        {6, 24, 42},  // 8
        {6, 26, 46},  // 9
        {6, 28, 50},  // 10
        {6, 30, 54},  // 11
        {6, 32, 58},  // 12
        {6, 34, 62},  // 13
        {6, 26, 46, 66},  // 14
        {6, 26, 48, 70},  // 15
        {6, 26, 50, 74},  // 16
        {6, 30, 54, 78},  // 17
        {6, 30, 56, 82},  // 18
        {6, 30, 58, 86},  // 19
        {6, 34, 62, 90},  // 20
        {6, 28, 50, 72, 94},  // 21
        {6, 26, 50, 74, 98},  // 22
        {6, 30, 54, 78, 102},  // 23
        {6, 28, 54, 80, 106},  // 24
        {6, 32, 58, 84, 110},  // 25
        {6, 30, 58, 86, 114},  // 26
        {6, 34, 62, 90, 118},  // 27
        {6, 26, 50, 74, 98, 122},  // 28
        {6, 30, 54, 78, 102, 126},  // 29
        {6, 26, 52, 78, 104, 130},  // 30
        {6, 30, 56, 82, 108, 134},  // 31
        {6, 34, 60, 86, 112, 138},  // 32
        {6, 30, 58, 86, 114, 142},  // 33
        {6, 34, 62, 90, 118, 146},  // 34
        {6, 30, 54, 78, 102, 126, 150},  // 35
        {6, 24, 50, 76, 102, 128, 154},  // 36
        {6, 28, 54, 80, 106, 132, 158},  // 37
        {6, 32, 58, 84, 110, 136, 162},  // 38
        {6, 26, 54, 82, 110, 138, 166},  // 39
        {6, 30, 58, 86, 114, 142, 170},  // 40
    };

    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];

    static {
        for (int i = 0; i < 8; i++) EXP[i] = 1 << i;
        for (int i = 8; i < 256; i++) EXP[i] = EXP[i - 4] ^ EXP[i - 5] ^ EXP[i - 6] ^ EXP[i - 8];
        for (int i = 256; i < 512; i++) EXP[i] = EXP[i - 255];
        for (int i = 0; i < 255; i++) LOG[EXP[i]] = i;
    }

    /* ======================= 对外 API ======================= */

    /**
     * 生成 QR 矩阵（不含静区，true=黑块）。内容按 UTF-8 编码成 Byte mode。
     * 返回 boolean[size][size]。
     */
    public static boolean[][] encode(String text) {
        byte[] data;
        try {
            data = text.getBytes("UTF-8");
        } catch (Exception e) {
            data = text.getBytes();
        }
        int version = 0;
        for (int v = 1; v <= 40; v++) {
            int need = 4 + (v < 10 ? 8 : 16) + data.length * 8;
            if (need <= bitLimit(v)) {
                version = v;
                break;
            }
        }
        if (version == 0) {
            throw new IllegalArgumentException("QR data too long: " + data.length);
        }

        byte[] raw = makeRawCodewords(data, version);
        int[][] blocks = getBlocks(version);
        byte[] codewords = interleave(raw, blocks);

        int bestMask = 0;
        int bestScore = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            int[][] m = buildMatrix(version, codewords, mask, true); // test 模式：不写 type info
            int score = lostPoint(m);
            if (score < bestScore) {
                bestScore = score;
                bestMask = mask;
            }
        }
        int[][] finalM = buildMatrix(version, codewords, bestMask, false);
        int size = finalM.length;
        boolean[][] out = new boolean[size][size];
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                out[r][c] = finalM[r][c] == 1;
            }
        }
        return out;
    }

    /** 画成 ARGB_8888 的 Bitmap（含静区 4 个模块），白底黑块。 */
    public static android.graphics.Bitmap toBitmap(String text, int sizePx) {
        boolean[][] m = encode(text);
        int n = m.length;
        int quiet = 4;
        int total = n + quiet * 2;
        int scale = Math.max(1, sizePx / total);
        int real = total * scale;
        int[] pixels = new int[real * real];
        int white = 0xFFFFFFFF;
        int black = 0xFF000000;
        for (int y = 0; y < real; y++) {
            int my = y / scale - quiet;
            for (int x = 0; x < real; x++) {
                int mx = x / scale - quiet;
                boolean dark = my >= 0 && my < n && mx >= 0 && mx < n && m[my][mx];
                pixels[y * real + x] = dark ? black : white;
            }
        }
        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(real, real,
                android.graphics.Bitmap.Config.ARGB_8888);
        bmp.setPixels(pixels, 0, real, 0, 0, real, real);
        return bmp;
    }

    /* ======================= 数据编码 ======================= */

    private static int bitLimit(int version) {
        int[] t = RS_BLOCKS_M[version - 1];
        int blocks = 0;
        for (int i = 0; i < t.length; i += 3) blocks += t[i] * t[i + 2];
        return blocks * 8;
    }

    /** 返回每块 {total, data} 的数组（按 RS 块表展开）。 */
    private static int[][] getBlocks(int version) {
        int[] t = RS_BLOCKS_M[version - 1];
        int count = 0;
        for (int i = 0; i < t.length; i += 3) count += t[i];
        int[][] blocks = new int[count][2];
        int k = 0;
        for (int i = 0; i < t.length; i += 3) {
            for (int j = 0; j < t[i]; j++) {
                blocks[k][0] = t[i + 1];  // total
                blocks[k][1] = t[i + 2];  // data
                k++;
            }
        }
        return blocks;
    }

    private static final class BitBuf {
        byte[] buf = new byte[256];
        int length = 0;

        void putBit(int bit) {
            int idx = length >> 3;
            if (idx >= buf.length) {
                byte[] nb = new byte[buf.length * 2];
                System.arraycopy(buf, 0, nb, 0, buf.length);
                buf = nb;
            }
            if (bit != 0) buf[idx] |= (byte) (0x80 >> (length & 7));
            length++;
        }

        void put(int num, int len) {
            for (int i = len - 1; i >= 0; i--) putBit((num >> i) & 1);
        }
    }

    private static byte[] makeRawCodewords(byte[] data, int version) {
        int limit = bitLimit(version);
        BitBuf bb = new BitBuf();
        bb.put(4, 4); // 0100 = Byte mode
        bb.put(data.length, version < 10 ? 8 : 16);
        for (byte b : data) bb.put(b & 0xFF, 8);
        if (bb.length > limit) throw new IllegalStateException("QR data overflow");
        // 终止符：最多 4 个 0
        int term = Math.min(limit - bb.length, 4);
        for (int i = 0; i < term; i++) bb.putBit(0);
        // 补到整字节
        while ((bb.length & 7) != 0) bb.putBit(0);
        // 填充 0xEC / 0x11
        int fill = (limit - bb.length) / 8;
        for (int i = 0; i < fill; i++) bb.put((i & 1) == 0 ? 0xEC : 0x11, 8);

        int n = limit / 8;
        byte[] raw = new byte[n];
        for (int i = 0; i < n; i++) raw[i] = bb.buf[i];
        return raw;
    }

    private static int gfMul(int a, int b) {
        if (a == 0 || b == 0) return 0;
        return EXP[(LOG[a] + LOG[b]) % 255];
    }

    /** RS 生成多项式（Nayuki 的 reedSolomonComputeDivisor）。 */
    private static int[] rsDivisor(int degree) {
        int[] result = new int[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = gfMul(result[j], root);
                if (j + 1 < degree) result[j] ^= result[j + 1];
            }
            root = gfMul(root, 2);
        }
        return result;
    }

    /** 计算一个块的 EC 码字（返回 degree 个字节）。 */
    private static int[] rsCompute(int[] data, int degree) {
        int[] divisor = rsDivisor(degree);
        int[] rem = new int[degree];
        for (int d : data) {
            int factor = d ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, degree - 1);
            rem[degree - 1] = 0;
            if (factor != 0) {
                for (int i = 0; i < degree; i++) {
                    rem[i] ^= gfMul(divisor[i], factor);
                }
            }
        }
        return rem;
    }

    /** 分块 + RS 纠错 + 交织。 */
    private static byte[] interleave(byte[] raw, int[][] blocks) {
        int maxDc = 0, maxEc = 0;
        int[][] dcs = new int[blocks.length][];
        int[][] ecs = new int[blocks.length][];
        int off = 0;
        for (int i = 0; i < blocks.length; i++) {
            int total = blocks[i][0];
            int dcCount = blocks[i][1];
            int ecCount = total - dcCount;
            int[] dc = new int[dcCount];
            for (int j = 0; j < dcCount; j++) dc[j] = raw[off + j] & 0xFF;
            off += dcCount;
            dcs[i] = dc;
            ecs[i] = rsCompute(dc, ecCount);
            if (dcCount > maxDc) maxDc = dcCount;
            if (ecCount > maxEc) maxEc = ecCount;
        }
        int totalLen = 0;
        for (int[] b : blocks) totalLen += b[0];
        byte[] out = new byte[totalLen];
        int p = 0;
        for (int i = 0; i < maxDc; i++) {
            for (int b = 0; b < blocks.length; b++) {
                if (i < dcs[b].length) out[p++] = (byte) dcs[b][i];
            }
        }
        for (int i = 0; i < maxEc; i++) {
            for (int b = 0; b < blocks.length; b++) {
                if (i < ecs[b].length) out[p++] = (byte) ecs[b][i];
            }
        }
        return out;
    }

    /* ======================= 矩阵构建 ======================= */

    private static int[][] buildMatrix(int version, byte[] data, int mask, boolean test) {
        int size = version * 4 + 17;
        int[][] m = new int[size][size];
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) m[r][c] = -1;
        }
        setupFinder(m, size, 0, 0);
        setupFinder(m, size, size - 7, 0);
        setupFinder(m, size, 0, size - 7);
        setupAlignment(m, size, version);
        setupTiming(m, size);
        setupTypeInfo(m, size, mask, test);
        if (version >= 7) setupVersionInfo(m, size, version, test);
        mapData(m, size, data, mask);
        return m;
    }

    private static void setupFinder(int[][] m, int size, int row, int col) {
        for (int r = -1; r <= 7; r++) {
            if (row + r < 0 || row + r >= size) continue;
            for (int c = -1; c <= 7; c++) {
                if (col + c < 0 || col + c >= size) continue;
                boolean dark = (r >= 0 && r <= 6 && (c == 0 || c == 6))
                        || (c >= 0 && c <= 6 && (r == 0 || r == 6))
                        || (r >= 2 && r <= 4 && c >= 2 && c <= 4);
                m[row + r][col + c] = dark ? 1 : 0;
            }
        }
    }

    private static void setupTiming(int[][] m, int size) {
        for (int r = 8; r < size - 8; r++) {
            if (m[r][6] == -1) m[r][6] = (r % 2 == 0) ? 1 : 0;
        }
        for (int c = 8; c < size - 8; c++) {
            if (m[6][c] == -1) m[6][c] = (c % 2 == 0) ? 1 : 0;
        }
    }

    private static void setupAlignment(int[][] m, int size, int version) {
        int[] pos = PATTERN_POSITION[version - 1];
        for (int i = 0; i < pos.length; i++) {
            for (int j = 0; j < pos.length; j++) {
                int row = pos[i], col = pos[j];
                if (m[row][col] != -1) continue;
                for (int r = -2; r <= 2; r++) {
                    for (int c = -2; c <= 2; c++) {
                        boolean dark = r == -2 || r == 2 || c == -2 || c == 2 || (r == 0 && c == 0);
                        m[row + r][col + c] = dark ? 1 : 0;
                    }
                }
            }
        }
    }

    private static int bitLength(int v) {
        return Integer.SIZE - Integer.numberOfLeadingZeros(v);
    }

    /** 2-bit EC 级 + 3-bit mask 的 BCH 校验（M 级 = 0）。 */
    private static int bchTypeInfo(int data) {
        int d = data << 10;
        int g15 = 0x537;
        while (bitLength(d) - bitLength(g15) >= 0) {
            d ^= g15 << (bitLength(d) - bitLength(g15));
        }
        return ((data << 10) | d) ^ 0x5412;
    }

    private static int bchTypeNumber(int data) {
        int d = data << 12;
        int g18 = 0x1F25;
        while (bitLength(d) - bitLength(g18) >= 0) {
            d ^= g18 << (bitLength(d) - bitLength(g18));
        }
        return (data << 12) | d;
    }

    private static void setupTypeInfo(int[][] m, int size, int mask, boolean test) {
        int data = mask; // EC M = 0
        int bits = bchTypeInfo(data);
        for (int i = 0; i < 15; i++) {
            boolean mod = !test && ((bits >> i) & 1) == 1;
            int v = mod ? 1 : 0;
            if (i < 6) m[i][8] = v;
            else if (i < 8) m[i + 1][8] = v;
            else m[size - 15 + i][8] = v;
        }
        for (int i = 0; i < 15; i++) {
            boolean mod = !test && ((bits >> i) & 1) == 1;
            int v = mod ? 1 : 0;
            if (i < 8) m[8][size - i - 1] = v;
            else if (i < 9) m[8][15 - i - 1 + 1] = v;
            else m[8][15 - i - 1] = v;
        }
        m[size - 8][8] = 1;
    }

    private static void setupVersionInfo(int[][] m, int size, int version, boolean test) {
        int bits = bchTypeNumber(version);
        for (int i = 0; i < 18; i++) {
            boolean mod = !test && ((bits >> i) & 1) == 1;
            m[i / 3][i % 3 + size - 8 - 3] = mod ? 1 : 0;
        }
        for (int i = 0; i < 18; i++) {
            boolean mod = !test && ((bits >> i) & 1) == 1;
            m[i % 3 + size - 8 - 3][i / 3] = mod ? 1 : 0;
        }
    }

    private static boolean maskFunc(int mask, int i, int j) {
        switch (mask) {
            case 0: return (i + j) % 2 == 0;
            case 1: return i % 2 == 0;
            case 2: return j % 3 == 0;
            case 3: return (i + j) % 3 == 0;
            case 4: return (i / 2 + j / 3) % 2 == 0;
            case 5: return (i * j) % 2 + (i * j) % 3 == 0;
            case 6: return ((i * j) % 2 + (i * j) % 3) % 2 == 0;
            case 7: return ((i * j) % 3 + (i + j) % 2) % 2 == 0;
            default: return false;
        }
    }

    private static void mapData(int[][] m, int size, byte[] data, int mask) {
        int inc = -1, row = size - 1, bitIndex = 7, byteIndex = 0;
        for (int col = size - 1; col > 0; col -= 2) {
            int cc = col;
            if (cc <= 6) cc -= 1;
            while (true) {
                for (int k = 0; k < 2; k++) {
                    int c = cc - k;
                    if (m[row][c] == -1) {
                        boolean dark = false;
                        if (byteIndex < data.length) {
                            dark = ((data[byteIndex] >> bitIndex) & 1) == 1;
                        }
                        if (maskFunc(mask, row, c)) dark = !dark;
                        m[row][c] = dark ? 1 : 0;
                        bitIndex--;
                        if (bitIndex == -1) {
                            byteIndex++;
                            bitIndex = 7;
                        }
                    }
                }
                row += inc;
                if (row < 0 || row >= size) {
                    row -= inc;
                    inc = -inc;
                    break;
                }
            }
        }
    }

    /* ======================= 掩码评分 ======================= */

    private static int lostPoint(int[][] m) {
        int n = m.length;
        int lost = 0;

        // level 1：行/列中连续同色 >=5 的段
        int[] container = new int[n + 1];
        for (int r = 0; r < n; r++) {
            int prev = m[r][0], len = 0;
            for (int c = 0; c < n; c++) {
                if (m[r][c] == prev) len++;
                else {
                    if (len >= 5) container[len]++;
                    len = 1;
                    prev = m[r][c];
                }
            }
            if (len >= 5) container[len]++;
        }
        for (int c = 0; c < n; c++) {
            int prev = m[0][c], len = 0;
            for (int r = 0; r < n; r++) {
                if (m[r][c] == prev) len++;
                else {
                    if (len >= 5) container[len]++;
                    len = 1;
                    prev = m[r][c];
                }
            }
            if (len >= 5) container[len]++;
        }
        for (int len = 5; len <= n; len++) lost += container[len] * (len - 2);

        // level 2：2x2 同色块
        for (int r = 0; r < n - 1; r++) {
            for (int c = 0; c < n - 1; c++) {
                int v = m[r][c];
                if (m[r][c + 1] == v && m[r + 1][c] == v && m[r + 1][c + 1] == v) lost += 3;
            }
        }

        // level 3：1:1:3:1:1 模式前后各 4 个空白
        int[] p1 = {1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0};
        int[] p2 = {0, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1};
        for (int r = 0; r < n; r++) {
            for (int c = 0; c <= n - 11; c++) {
                if (matches(m, r, c, p1, true) || matches(m, r, c, p2, true)) lost += 40;
            }
        }
        for (int c = 0; c < n; c++) {
            for (int r = 0; r <= n - 11; r++) {
                if (matches(m, r, c, p1, false) || matches(m, r, c, p2, false)) lost += 40;
            }
        }

        // level 4：黑白比例偏离 50%
        long dark = 0;
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) if (m[r][c] == 1) dark++;
        }
        double percent = (double) dark / (n * n);
        int rating = (int) (Math.abs(percent * 100 - 50) / 5);
        lost += rating * 10;

        return lost;
    }

    private static boolean matches(int[][] m, int r, int c, int[] p, boolean horizontal) {
        for (int i = 0; i < p.length; i++) {
            int v = horizontal ? m[r][c + i] : m[r + i][c];
            if (v != p[i]) return false;
        }
        return true;
    }
}
