package app.omnipaws.browser;

/** Pixel geometry for the content area only. Leave navigation outside the panel. */
final class MiniBounds {
    static final int MAX_STEP = 3;
    final int left, top, width, pageHeight;

    private MiniBounds(int left, int top, int width, int pageHeight) {
        this.left = left;
        this.top = top;
        this.width = width;
        this.pageHeight = pageHeight;
    }

    // The header contains five controls. Keep at least two touch targets of page height.
    static MiniBounds fit(int w, int h, int target, int header, int step,
                          int x, int y, boolean folded) {
        if (target <= 0 || header < target || step < 0 || step > MAX_STEP ||
                w < 5L * target || h < header + 2L * target) return null;
        int percent = 65 + 10 * step;
        int width = folded ? 3 * target : Math.max(5 * target, (int)(w * (long)percent / 100));
        int page = folded ? 0 : Math.max(2 * target, (int)((h - header) * (long)percent / 100));
        return new MiniBounds(Math.max(0, Math.min(w - width, x)),
                Math.max(0, Math.min(h - header - page, y)), width, page);
    }
}
