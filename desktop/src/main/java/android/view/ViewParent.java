package android.view;

/** ViewParent 桩：只作为 {@code View.getParent()} 的返回类型。 */
public interface ViewParent {
    ViewParent getParent();
}
