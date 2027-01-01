package app.omnipaws.browser;

public final class MiniChecks {
    private static int cases;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("mini geometry failed after " + cases + " cases");
    }

    public static void main(String[] args) {
        int[] drags = {Integer.MIN_VALUE, -1, 0, 7, 240, Integer.MAX_VALUE};
        for (int scale : new int[]{1, 2, 3}) {
            int target = 48 * scale;
            for (int h : new int[]{48, 61, 90}) {
                int header = h * scale;
                for (int w : new int[]{0, 239, 240, 280, 320, 360, 640}) {
                    for (int height : new int[]{0, h+95, h+96, 180, 260, 650}) {
                        int available = w * scale, area = height * scale;
                        for (int x : drags) for (int y : drags) for (boolean fold : new boolean[]{false, true}) {
                            int prevWidth = 0, prevPage = 0;
                            for (int step = 0; step <= MiniBounds.MAX_STEP; step++) {
                                MiniBounds m = MiniBounds.fit(available, area, target, header, step, x, y, fold);
                                if (w < 240 || height < h+96) {
                                    check(m == null);
                                } else {
                                    check(m != null && m.left >= 0 && m.top >= 0);
                                    check(m.left + m.width <= available && m.top + header + m.pageHeight <= area);
                                    check(fold ? m.pageHeight == 0 && m.width == 3*target :
                                            m.pageHeight >= 2*target && m.width >= 5*target);
                                    check(m.width >= prevWidth && m.pageHeight >= prevPage);
                                    check(m.left == Math.max(0, Math.min(available - m.width, x)));
                                    check(m.top == Math.max(0, Math.min(area - header - m.pageHeight, y)));
                                    prevWidth = m.width;
                                    prevPage = m.pageHeight;
                                }
                                cases++;
                            }
                        }
                    }
                }
            }
        }
        check(MiniBounds.fit(320, 640, 0, 48, 0, 0, 0, false) == null);
        check(MiniBounds.fit(320, 640, 48, 47, 0, 0, 0, false) == null);
        check(MiniBounds.fit(320, 640, 48, 48, -1, 0, 0, false) == null);
        check(MiniBounds.fit(320, 640, 48, 48, 4, 0, 0, false) == null);
        System.out.println("MINI_GEOMETRY_PASS matrix_cases=" + cases + " invalid_inputs=4 device=NOT_TESTED");
    }
}
