package android.view;

/**
 * WindowManager 桩：只提供 LayoutParams（jar 直接读写 width/height 字段来限制弹窗尺寸）
 * 与 getDefaultDisplay（`merge/Z/e`、`merge/C0/j/k` 用它算弹窗宽度）。
 */
public interface WindowManager {

    Display getDefaultDisplay();

    /** 桌面实现：固定一块 Display（尺寸取自 Resources 的 DisplayMetrics）。 */
    static WindowManager desktop(android.util.DisplayMetrics metrics) {
        return new DesktopWindowManager(metrics);
    }

    class LayoutParams extends ViewGroup.LayoutParams {
        public static final int MATCH_PARENT = -1;
        public static final int WRAP_CONTENT = -2;

        public int x;
        public int y;
        public int gravity;
        public int type;
        public int flags;
        public float dimAmount = 1f;

        public LayoutParams() {
            super(MATCH_PARENT, WRAP_CONTENT);
        }

        public LayoutParams(int width, int height) {
            super(width, height);
        }
    }
}

/** WindowManager 的桌面实现：固定一块 Display，不涉及真实窗口。 */
final class DesktopWindowManager implements WindowManager {

    private final Display display;

    DesktopWindowManager(android.util.DisplayMetrics metrics) {
        this.display = new Display(metrics);
    }

    @Override
    public Display getDefaultDisplay() {
        return display;
    }
}
