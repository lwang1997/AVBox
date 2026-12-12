package android.view;

/**
 * WindowManager 桩：只提供 LayoutParams（jar 直接读写 width/height 字段来限制弹窗尺寸）。
 */
public interface WindowManager {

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
